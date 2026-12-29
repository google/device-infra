import {getDebugNode, provideZonelessChangeDetection} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of} from 'rxjs';

import {DimensionList} from '../../../../../core/models/device_config_models';
import {
  GetHostConfigResult,
  HostConfigUiStatus,
} from '../../../../../core/models/host_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {deriveHostConfigView} from './host_config_v2_utils';
import {HostDefaultsSectionComponent} from './host_defaults_section';

const EMPTY_UI: HostConfigUiStatus = {
  hostAdmins: {},
  deviceConfigMode: {},
  deviceConfig: {sectionStatus: {}, subSections: {}},
  hostProperties: {sectionStatus: {}},
  deviceDiscovery: {},
};

function makeView(overrides: Partial<GetHostConfigResult> = {}) {
  return deriveHostConfigView(
    {uiStatus: EMPTY_UI, editAccess: {editable: true}, ...overrides},
    'host-1',
  );
}

describe('HostDefaultsSectionComponent', () => {
  let fixture: ComponentFixture<HostDefaultsSectionComponent>;
  let root: HTMLElement;

  beforeEach(async () => {
    const configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDimensionValueSuggestions',
    ]);
    configService.getDimensionValueSuggestions.and.returnValue(
      of({candidateValues: []}),
    );
    await TestBed.configureTestingModule({
      imports: [HostDefaultsSectionComponent, NoopAnimationsModule],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: configService},
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(HostDefaultsSectionComponent);
    root = fixture.nativeElement as HTMLElement;
  });

  it('guards intro offsetHeight when hidden and captures it when visible', async () => {
    const view = makeView({
      deviceCountInfo: {shown: {deviceCount: 3, volatileIdDeviceCount: 1}},
    });
    fixture.componentRef.setInput('view', view);
    fixture.componentRef.setInput('admins', []);
    fixture.detectChanges();
    await fixture.whenStable();

    const intro = root.querySelector<HTMLElement>('.hds-intro')!;
    expect(intro.textContent).toContain(
      '1 device without a stable ID always uses this config.',
    );

    // Hidden on another tab: offsetHeight is 0, so inline min-height stays unset.
    root.style.display = 'none';
    fixture.componentInstance.captureIntroHeight();
    fixture.componentRef.setInput('drift', {state: 'failed'});
    fixture.detectChanges();
    expect(intro.style.minHeight).toBe('');

    // Visible: captures rendered height and emits retryDrift.
    root.style.display = '';
    fixture.componentRef.setInput('drift', {state: 'loading'});
    fixture.detectChanges();
    const expected = intro.offsetHeight;
    expect(expected).toBeGreaterThan(0);
    fixture.componentInstance.captureIntroHeight();
    fixture.componentRef.setInput('drift', {state: 'failed'});
    fixture.detectChanges();
    expect(intro.style.minHeight).toBe(`${expected}px`);
    expect(intro.textContent).toContain(
      'Couldn\u2019t compare the devices on this host.',
    );

    const retry = jasmine.createSpy('retry');
    fixture.componentInstance.retryDrift.subscribe(retry);
    intro.querySelector('button')!.click();
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('shows sticky filter above 10 dims, reflects live admins, copies without Wi-Fi, and jumps to problems', async () => {
    const dims = Array.from({length: 11}, (unused, i) => ({
      name: `k${i}`,
      value: 'v',
    }));
    const view = makeView({
      hostConfig: {
        permissions: {hostAdmins: []},
        deviceConfigMode: 'PER_DEVICE',
        deviceConfig: {dimensions: {supported: dims, required: []}},
        hostProperties: [],
        deviceDiscovery: {
          monitoredDeviceUuids: [],
          testbedUuids: [],
          miscDeviceUuids: [],
          overTcpIps: [],
          overSshDevices: [],
          manekiSpecs: [],
        },
      },
    });
    fixture.componentRef.setInput('view', view);
    fixture.componentRef.setInput('admins', []);
    fixture.detectChanges();
    await fixture.whenStable();

    const comp = fixture.componentInstance;
    expect(root.querySelector('.hds-dims-find')).not.toBeNull();
    expect(root.textContent).toContain(
      'None. Anyone at Google can change this host and its devices.',
    );

    fixture.componentRef.setInput('admins', ['alice']);
    fixture.detectChanges();
    expect(comp.items()[0].values).toEqual(['alice']);
    expect(comp.items()[0].changed).toBeTrue();

    comp.wifi.set({ssid: '   ', psk: '', scanSsid: false});
    fixture.detectChanges();
    expect(comp.items().find((item) => item.key === 'wifi')?.values).toEqual(
      [],
    );
    expect(root.querySelector('tr[data-item="wifi"]')?.textContent).toContain(
      'Not set',
    );
    comp.wifi.set({ssid: '', psk: '', scanSsid: false});
    fixture.detectChanges();

    const source = makeView({
      hostConfig: {
        permissions: {hostAdmins: ['bob']},
        deviceConfigMode: 'PER_DEVICE',
        deviceConfig: {
          permissions: {executors: ['ci']},
          wifi: {
            type: 'custom',
            ssid: 'skip-me',
            psk: '',
            hasPsk: true,
            scanSsid: false,
          },
          settings: {maxConsecutiveFail: 2, maxConsecutiveTest: 50},
        },
        hostProperties: [],
        deviceDiscovery: view.saved.discovery,
      },
    });
    comp.fillFromCopy(source.saved, false);
    fixture.detectChanges();
    expect(comp.dirtySubfields()).toEqual({
      executors: true,
      wifi: false,
      dimensions: true,
      settings: true,
    });
    expect(root.querySelector('.hds-dims-find')).not.toBeNull();

    const dimForm = getDebugNode(root.querySelector('app-dimension-form')!)!
      .componentInstance as DimensionFormComponent;
    dimForm.fill([
      {
        name: 'empty',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        values: [],
      },
    ]);
    const filterInput = root.querySelector<HTMLInputElement>(
      '.hds-dims-find input',
    )!;
    filterInput.value = 'zzz';
    filterInput.dispatchEvent(new Event('input', {bubbles: true}));
    fixture.detectChanges();

    expect(comp.editing()).toBeFalse();
    comp.focusNextProblem();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(comp.editing()).toBeTrue();
    expect(filterInput.value).toBe('');
    const valueInput = root.querySelector(
      'app-dimension-form input.dfm-value-input',
    );
    expect(valueInput).not.toBeNull();
    expect(document.activeElement).toBe(valueInput);

    comp.reset();
    fixture.detectChanges();
    expect(comp.isDirty()).toBeFalse();
  });
});
