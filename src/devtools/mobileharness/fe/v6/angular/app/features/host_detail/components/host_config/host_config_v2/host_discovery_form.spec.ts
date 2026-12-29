import {provideZonelessChangeDetection} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {DeviceDiscoverySettings} from '../../../../../core/models/host_config_models';
import {
  buildManekiTypeOptions,
  buildSshTypeOptions,
  formatManekiTypeLabel,
  HostDiscoveryFormComponent,
  MANEKI_DETECTOR_OPTIONS,
} from './host_discovery_form';

function makeDiscovery(
  overrides: Partial<DeviceDiscoverySettings> = {},
): DeviceDiscoverySettings {
  return {
    monitoredDeviceUuids: [],
    testbedUuids: [],
    miscDeviceUuids: [],
    overTcpIps: [],
    overSshDevices: [],
    manekiSpecs: [],
    ...overrides,
  };
}

describe('HostDiscoveryFormComponent', () => {
  let fixture: ComponentFixture<HostDiscoveryFormComponent>;
  let root: HTMLElement;

  function button(label: string): HTMLButtonElement {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (btn) => btn.textContent?.trim().endsWith(label),
    )!;
  }

  function typeInto(input: HTMLInputElement, value: string): void {
    input.value = value;
    input.dispatchEvent(new Event('input', {bubbles: true}));
  }

  async function render(
    discovery: DeviceDiscoverySettings,
    readOnly = false,
  ): Promise<HostDiscoveryFormComponent> {
    fixture = TestBed.createComponent(HostDiscoveryFormComponent);
    fixture.componentRef.setInput('discovery', discovery);
    fixture.componentRef.setInput('readOnly', readOnly);
    fixture.detectChanges();
    await fixture.whenStable();
    root = fixture.nativeElement as HTMLElement;
    return fixture.componentInstance;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [HostDiscoveryFormComponent, NoopAnimationsModule],
      providers: [provideZonelessChangeDetection()],
    }).compileComponents();
  });

  it('builds Maneki and SSH options preserving unknown stored values', () => {
    expect(MANEKI_DETECTOR_OPTIONS.map((o) => o.label)).toEqual([
      'Android',
      'Roku',
      'RDK',
      'Raspberry Pi',
      'PS4',
      'PS5',
      'Xbox',
      'Generic',
    ]);
    expect(buildManekiTypeOptions('custom_box')[0].value).toBe('custom_box');
    expect(formatManekiTypeLabel('raspberry_pi')).toBe('Raspberry Pi');
    const ssh = buildSshTypeOptions('CustomSsh');
    expect(ssh[0]).toEqual({label: 'CustomSsh', value: 'CustomSsh'});
    expect(ssh[1]).toEqual({label: 'Not set', value: ''});
  });

  it('renders read-only facts without SSH passwords', async () => {
    await render(
      makeDiscovery({
        monitoredDeviceUuids: ['u1'],
        overSshDevices: [
          {
            ipAddress: '10.0.0.1',
            username: 'root',
            password: 'secret-value',
            sshDeviceType: 'ChromeOsDevice',
          },
        ],
        manekiSpecs: [{type: 'xbox', macAddress: 'aa:bb:cc'}],
      }),
      true,
    );
    expect(root.textContent).toContain('u1');
    expect(root.textContent).toContain('10.0.0.1');
    expect(root.textContent).toContain('Xbox aa:bb:cc');
    expect(root.textContent).not.toContain('secret-value');
  });

  it('expands empty ID lists, validates SSH ports and Maneki MAC, preserves hasPassword, and resets', async () => {
    const comp = await render(
      makeDiscovery({
        overSshDevices: [
          {
            ipAddress: '10.0.0.2',
            username: 'lab',
            password: '',
            hasPassword: true,
            sshDeviceType: 'UnknownType',
            port: 2222,
          },
        ],
      }),
    );
    expect(comp.isDirty()).toBeFalse();
    expect(comp.draft().overSshDevices[0]).toEqual({
      ipAddress: '10.0.0.2',
      username: 'lab',
      password: '',
      hasPassword: true,
      sshDeviceType: 'UnknownType',
      port: 2222,
    });

    // Expand an empty ID list with Add.
    const addTcp = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Add to Devices over TCP"]',
    )!;
    addTcp.click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(addTcp.classList.contains('hdf-off')).toBeTrue();

    // Port validation is immediate; blank omits port.
    const portInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Port"]',
    )!;
    typeInto(portInput, '70000');
    fixture.detectChanges();
    expect(comp.problemCount()).toBe(1);
    expect(root.textContent).toContain(
      'Enter a port from 1 to 65535, or leave it empty for 22.',
    );
    typeInto(portInput, '');
    fixture.detectChanges();
    expect(comp.problemCount()).toBe(0);
    expect(comp.draft().overSshDevices[0].port).toBeUndefined();
    expect(comp.draft().overSshDevices[0].hasPassword).toBeTrue();

    // Add SSH row (missing IP) and Maneki detector (missing MAC).
    button('Add SSH device').click();
    button('Add detector').click();
    fixture.detectChanges();
    expect(comp.problemCount()).toBe(2);
    comp.focusFirstProblem();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(root.textContent).toContain('Enter an IP address, or remove the row.');

    const ipInputs = root.querySelectorAll<HTMLInputElement>(
      'input[aria-label="IP address"]',
    );
    typeInto(ipInputs[1], '10.0.0.3');
    fixture.detectChanges();
    comp.focusFirstProblem();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(root.textContent).toContain(
      'Enter a MAC address, or remove the row.',
    );

    comp.reset();
    fixture.detectChanges();
    expect(comp.isDirty()).toBeFalse();
    expect(comp.problemCount()).toBe(0);
    expect(addTcp.classList.contains('hdf-off')).toBeFalse();
  });
});
