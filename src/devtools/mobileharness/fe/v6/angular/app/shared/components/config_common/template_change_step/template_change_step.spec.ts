import {ComponentFixture, TestBed} from '@angular/core/testing';

import {DimensionList} from '../../../../core/models/device_config_models';
import {getDeviceKey} from '../../../utils/device_target_utils';
import {
  TemplateChangeStep,
  TemplateChangeStepComponent,
} from './template_change_step';

describe('TemplateChangeStepComponent', () => {
  let fixture: ComponentFixture<TemplateChangeStepComponent>;

  const STEP: TemplateChangeStep = {
    change: {
      removedValues: ['wipe'],
      addedValues: ['test_harness'],
    },
    drift: {
      name: 'recovery',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      templateValues: ['test_harness'],
      groups: [
        {
          removedValues: ['wipe'],
          addedValues: ['test_harness'],
          devices: [
            {deviceId: 'd1', hostName: 'h1'},
            {deviceId: 'd2', hostName: 'h2'},
          ],
          hostCount: 2,
        },
        {
          keptValues: ['test_harness'],
          removedValues: ['none'],
          devices: [{deviceId: 'd3', hostName: 'h1'}],
          hostCount: 1,
        },
      ],
      alreadyMatchesCount: 4,
    },
  };

  function getText(): string {
    return (fixture.nativeElement.textContent as string).replace(/\s+/g, ' ');
  }

  function queryAll(selector: string): HTMLElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLElement>(selector));
  }

  function queryInputs(selector: string): HTMLInputElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLInputElement>(selector));
  }

  function getChips(container: HTMLElement): string[] {
    return Array.from(
      container.querySelectorAll('mat-chip'),
      (chip) => chip.textContent?.trim() ?? '',
    );
  }

  /** Returns the checkboxes: all devices first, then one per group. */
  function getCheckboxes(): HTMLInputElement[] {
    return queryInputs('.sgt-row .sgt-check input');
  }

  function getSelection(): string[] {
    return Array.from(
      fixture.componentInstance.selectedDeviceKeys(),
      (key) => (JSON.parse(key) as string[])[1],
    ).sort();
  }

  function render(step = STEP, selectedDeviceIds = ['d1', 'd2']): void {
    fixture = TestBed.createComponent(TemplateChangeStepComponent);
    fixture.componentRef.setInput('step', step);
    const devices = (step.drift.groups ?? []).flatMap(
      (group) => group.devices ?? [],
    );
    fixture.componentRef.setInput(
      'selectedDeviceKeys',
      new Set(
        devices
          .filter(({deviceId}) => selectedDeviceIds.includes(deviceId))
          .map(getDeviceKey),
      ),
    );
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TemplateChangeStepComponent],
    }).compileComponents();
  });

  it('shows the change of the dimension', () => {
    render();

    expect(getText()).toContain('Template change recovery');
    expect(getChips(queryAll('app-dimension-target-summary')[0])).toEqual([
      '\u2212wipe',
      '+test_harness',
    ]);
    expect(getText()).not.toContain('Required dimension');
  });

  it('warns about what the change of a Required dimension means for tests', () => {
    render({
      ...STEP,
      drift: {
        ...STEP.drift,
        name: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        templateValues: ['shared'],
      },
    });

    expect(getText()).toContain('Required dimension');
    expect(getText()).toContain(
      'Tests must explicitly request matching pool values to use these devices.',
    );
  });

  it('warns that removing a Required dimension opens the devices to more tests', () => {
    render({
      change: {
        removedValues: ['shared'],
      },
      drift: {
        ...STEP.drift,
        name: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        templateValues: [],
      },
    });

    expect(getText()).toContain(
      'Removing pool allows tests that don\u2019t specify pool to run on these devices.',
    );
  });

  it('lists the devices by their current values with what the change does to them', () => {
    render();

    const rows = queryAll('.sgt-row').slice(1);
    expect(rows[0].textContent).toContain('2 devices');
    expect(rows[0].textContent).toContain('on 2 hosts');
    expect(getChips(rows[0])).toEqual(['\u2212wipe', '+test_harness']);
    expect(rows[1].textContent).toContain('d3');
    expect(rows[1].textContent).toContain('h1');
    expect(getChips(rows[1])).toEqual(['test_harness', '\u2212none']);
    expect(getText()).toContain(
      'Devices are grouped by their current recovery values.',
    );
    expect(getText()).toContain('4 devices already have the template values.');
    expect(getText()).not.toContain('read-only');
  });

  it('shows which devices are selected', () => {
    render();

    const [all, firstGroup, secondGroup] = getCheckboxes();
    expect(all.checked).toBeFalse();
    expect(all.indeterminate).toBeTrue();
    expect(firstGroup.checked).toBeTrue();
    expect(secondGroup.checked).toBeFalse();
  });

  it('selects and deselects the devices of a group', () => {
    render();
    const [, firstGroup, secondGroup] = getCheckboxes();

    secondGroup.click();
    expect(getSelection()).toEqual(['d1', 'd2', 'd3']);

    firstGroup.click();
    expect(getSelection()).toEqual(['d3']);
  });

  it('selects and deselects all devices', () => {
    render();
    const [all] = getCheckboxes();

    all.click();
    expect(getSelection()).toEqual(['d1', 'd2', 'd3']);

    all.click();
    fixture.detectChanges();
    expect(getSelection()).toEqual([]);
    expect(getText()).toContain(
      'No devices are selected, so existing devices keep their current recovery.',
    );
  });

  it('lists the devices of a group to select them one by one', () => {
    render();
    expect(queryAll('.sgt-group-target').length).toBe(0);

    queryAll('.sgt-expand')[0].click();
    fixture.detectChanges();

    expect(
      queryAll('.sgt-group-target > span').map((part) =>
        part.textContent?.trim(),
      ),
    ).toEqual(['d1', 'h1', 'd2', 'h2']);

    queryInputs('.sgt-group-target .sgt-check input')[0].click();
    fixture.detectChanges();

    expect(getSelection()).toEqual(['d2']);
    expect(getCheckboxes()[1].indeterminate).toBeTrue();
  });

  it('selects devices with the same ID on different hosts one by one', () => {
    render(
      {
        drift: {
          ...STEP.drift,
          groups: [
            {
              addedValues: ['test_harness'],
              devices: [
                {deviceId: 'd1', hostName: 'h1'},
                {deviceId: 'd1', hostName: 'h2'},
              ],
              hostCount: 2,
            },
          ],
        },
      },
      [],
    );
    queryAll('.sgt-expand')[0].click();
    fixture.detectChanges();

    queryInputs('.sgt-group-target .sgt-check input')[1].click();
    fixture.detectChanges();

    expect([...fixture.componentInstance.selectedDeviceKeys()]).toEqual([
      getDeviceKey({deviceId: 'd1', hostName: 'h2'}),
    ]);
    expect(
      queryInputs('.sgt-group-target .sgt-check input').map(
        (input) => input.checked,
      ),
    ).toEqual([false, true]);
  });

  it('supports 1P custom summary, selection count, copy overrides, and blocked targets', () => {
    render(
      {
        drift: {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          templateValues: ['shared'],
          groups: [
            {
              removedValues: ['old'],
              addedValues: ['shared'],
              devices: [{deviceId: 'd1', hostName: 'h1'}],
              cautions: ['Caution text'],
            },
          ],
          alreadyMatchesCount: 2,
        },
      },
      ['d1'],
    );
    fixture.componentRef.setInput('summaryHeading', 'Default value');
    fixture.componentRef.setInput('itemHint', 'Required dimension');
    fixture.componentRef.setInput('showSelectionCount', true);
    fixture.componentRef.setInput('alreadyMatchesText', '');
    fixture.componentRef.setInput('maxChipsPerKind', 6);
    fixture.componentRef.setInput('clampChips', true);
    fixture.componentRef.setInput('blockedGroups', [
      {
        reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
        contacts: ['alice'],
        devices: [{deviceId: 'd2'}],
      },
    ]);
    fixture.detectChanges();

    expect(queryAll('app-dimension-target-summary').length).toBe(0);
    expect(queryAll('.tcs-item-hint')[0].textContent?.trim()).toBe(
      'Required dimension',
    );
    expect(getText()).toContain('Default value');
    expect(getText()).toContain(
      'Tests must explicitly request matching pool values to use these devices.',
    );
    expect(getText()).toContain('1 of 1 device selected.');
    expect(getText()).not.toContain('template values');
    expect(getText()).toContain('1 of 2 devices can\u2019t be updated');
    expect(queryAll('.cbt-head')[0].getAttribute('aria-expanded')).toBe('false');

    // When every differing device is blocked, hide the table and open blocked.
    fixture.componentRef.setInput('step', {
      drift: {name: 'Owners', templateValues: ['bob'], groups: []},
    });
    fixture.componentRef.setInput('selectedDeviceKeys', new Set());
    fixture.componentRef.setInput('showHeadings', false);
    fixture.detectChanges();

    expect(queryAll('h3.tcs-heading').length).toBe(0);
    expect(queryAll('app-selectable-groups-table').length).toBe(0);
    expect(queryAll('.cbt-head')[0].getAttribute('aria-expanded')).toBe('true');
    expect(getText()).toContain('1 of 1 device can\u2019t be updated');
  });
});
