import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {SelectableGroupsTableComponent} from './selectable_groups_table';
import {SelectableGroup} from './selectable_groups_table_utils';

const D1 = JSON.stringify(['h1', 'd1']);
const D2 = JSON.stringify(['h2', 'd2']);
const D3 = JSON.stringify(['h1', 'd3']);

interface TestGroup extends SelectableGroup {
  readonly change: string;
}

@Component({
  standalone: true,
  imports: [SelectableGroupsTableComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-selectable-groups-table
      [groups]="groups()"
      [(selectedKeys)]="selectedIds"
      [noun]="noun()"
      [pageSize]="pageSize()"
      [stickyHeader]="stickyHeader()"
      [stableLayout]="stableLayout()"
      changesHeader="Changes"
    >
      <ng-template #changesCell let-group>
        <span class="test-change">{{ group.change }}</span>
      </ng-template>
    </app-selectable-groups-table>
  `,
})
class TestHost {
  readonly groups = signal<readonly TestGroup[]>([
    {
      change: 'first change',
      hostCount: 2,
      devices: [
        {deviceId: 'd1', hostName: 'h1'},
        {deviceId: 'd2', hostName: 'h2'},
      ],
    },
    {change: 'second change', devices: [{deviceId: 'd3', hostName: 'h1'}]},
  ]);
  readonly selectedIds = signal<ReadonlySet<string>>(new Set([D1, D2]));
  readonly noun = signal<'device' | 'host'>('device');
  readonly pageSize = signal<number | null>(null);
  readonly stickyHeader = signal(false);
  readonly stableLayout = signal(false);
}

describe('SelectableGroupsTableComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function queryAll(selector: string): HTMLElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLElement>(selector));
  }

  function queryInputs(selector: string): HTMLInputElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLInputElement>(selector));
  }

  /** Returns the checkboxes: all first, then one per group. */
  function getCheckboxes(): HTMLInputElement[] {
    return queryInputs('.sgt-row .sgt-check input');
  }

  function getSelection(): string[] {
    return [...fixture.componentInstance.selectedIds()].sort();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('lists each group with its devices and the projected change', () => {
    const [head, first, second] = queryAll('.sgt-row');

    expect(head.textContent).toContain('Devices');
    expect(head.textContent).toContain('Changes');
    expect(first.textContent).toContain('2 devices');
    expect(first.textContent).toContain('on 2 hosts');
    expect(first.querySelector('.test-change')?.textContent).toBe(
      'first change',
    );
    expect(second.textContent).toContain('d3');
    expect(second.textContent).toContain('h1');
    expect(second.querySelector('.test-change')?.textContent).toBe(
      'second change',
    );
  });

  it('counts hosts and leaves out what hosts do not have', () => {
    fixture.componentInstance.noun.set('host');
    fixture.componentInstance.groups.set([
      {change: 'c', hostNames: ['host-1', 'host-2']},
    ]);
    fixture.detectChanges();

    const [head, first] = queryAll('.sgt-row');
    expect(head.textContent).toContain('Hosts');
    expect(first.textContent).toContain('2 hosts');
    expect(first.textContent).not.toContain(' on ');
    const table = fixture.nativeElement.querySelector('table') as HTMLElement;
    expect(table.getAttribute('aria-label')).toBe('Hosts to update');

    queryAll('.sgt-expand')[0].click();
    fixture.detectChanges();

    // A host has no host of its own to show.
    expect(
      queryAll('.sgt-group-target > span').map((part) =>
        part.textContent?.trim(),
      ),
    ).toEqual(['host-1', 'host-2']);
  });

  it('keeps devices with the same ID on different hosts independent', () => {
    fixture.componentInstance.groups.set([
      {
        change: 'same id',
        devices: [
          {deviceId: 'd1', hostName: 'h1'},
          {deviceId: 'd1', hostName: 'h2'},
        ],
      },
    ]);
    fixture.componentInstance.selectedIds.set(new Set([D1]));
    fixture.detectChanges();
    queryAll('.sgt-expand')[0].click();
    fixture.detectChanges();
    const [first, second] = queryInputs('.sgt-group-target .sgt-check input');
    expect(first.checked).toBeTrue();
    expect(second.checked).toBeFalse();
    expect(first.getAttribute('aria-label')).toBe('Update d1 on h1');
    expect(second.getAttribute('aria-label')).toBe('Update d1 on h2');
    second.click();
    expect(getSelection()).toEqual([D1, JSON.stringify(['h2', 'd1'])]);
  });

  it('names what each group checkbox updates', () => {
    const [, firstGroup, secondGroup] = getCheckboxes();
    expect(firstGroup.getAttribute('aria-label')).toBe('Update 2 devices');
    expect(secondGroup.getAttribute('aria-label')).toBe('Update d3 on h1');

    fixture.componentInstance.noun.set('host');
    fixture.componentInstance.groups.set([{change: 'c', hostNames: ['host-1']}]);
    fixture.detectChanges();

    expect(getCheckboxes()[1].getAttribute('aria-label')).toBe('Update host-1');
  });

  it('shows which devices are selected', () => {
    const [all, firstGroup, secondGroup] = getCheckboxes();

    expect(all.checked).toBeFalse();
    expect(all.indeterminate).toBeTrue();
    expect(firstGroup.checked).toBeTrue();
    expect(secondGroup.checked).toBeFalse();
  });

  it('does not count selected devices that are not listed', () => {
    // As many keys as listed devices, but only one of them is listed.
    fixture.componentInstance.selectedIds.set(new Set([D1, 'gone', 'other']));
    fixture.detectChanges();

    const [all, firstGroup] = getCheckboxes();
    expect(all.checked).toBeFalse();
    expect(all.indeterminate).toBeTrue();
    expect(firstGroup.checked).toBeFalse();
    expect(firstGroup.indeterminate).toBeTrue();

    fixture.componentInstance.selectedIds.set(new Set([D1, D2, D3, 'gone']));
    fixture.detectChanges();

    expect(getCheckboxes()[0].checked).toBeTrue();
  });

  it('selects nothing in a table without devices', () => {
    fixture.componentInstance.groups.set([{change: 'c', devices: []}]);
    fixture.componentInstance.selectedIds.set(new Set());
    fixture.detectChanges();

    const [all, group] = getCheckboxes();
    expect(all.checked).toBeFalse();
    expect(all.indeterminate).toBeFalse();
    expect(group.checked).toBeFalse();
  });

  it('closes the opened groups when the groups change', () => {
    queryAll('.sgt-expand')[0].click();
    fixture.detectChanges();
    expect(queryAll('.sgt-group-target').length).toBe(2);

    fixture.componentInstance.groups.set([
      {change: 'c', devices: [{deviceId: 'd4'}, {deviceId: 'd5'}]},
    ]);
    fixture.detectChanges();

    expect(queryAll('.sgt-group-target').length).toBe(0);
  });

  it('selects and deselects the devices of a group', () => {
    const [, firstGroup, secondGroup] = getCheckboxes();

    secondGroup.click();
    expect(getSelection()).toEqual([D1, D3, D2]);

    firstGroup.click();
    expect(getSelection()).toEqual([D3]);
  });

  it('selects and deselects all devices', () => {
    const [all] = getCheckboxes();

    all.click();
    expect(getSelection()).toEqual([D1, D3, D2]);

    all.click();
    expect(getSelection()).toEqual([]);
  });

  it('lists the devices of a group to select them one by one', () => {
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

    expect(getSelection()).toEqual([D2]);
    expect(getCheckboxes()[1].indeterminate).toBeTrue();
  });

  it('reads hostNames when devices is empty and hides hostCount on host rows', () => {
    fixture.componentInstance.noun.set('host');
    fixture.componentInstance.groups.set([
      {change: 'c', devices: [], hostNames: ['host-1', 'host-2'], hostCount: 0},
    ]);
    fixture.detectChanges();

    const first = queryAll('.sgt-row')[1];
    expect(first.textContent).toContain('2 hosts');
    expect(first.querySelector('.sgt-sub')).toBeNull();
  });

  it('pages groups while keeping select-all across every group, plus cautions', () => {
    const many: TestGroup[] = Array.from({length: 12}, (_, i) => ({
      change: `c-${i}`,
      hostCount: i === 0 ? 1 : 0,
      cautions: i === 0 ? ['You would lose access to these devices.'] : [],
      devices:
        i === 0
          ? [
              {deviceId: 'd-0a', hostName: 'only-host'},
              {deviceId: 'd-0b', hostName: 'only-host'},
            ]
          : [{deviceId: `d-${i}a`}, {deviceId: `d-${i}b`}],
    }));
    fixture.componentInstance.groups.set(many);
    fixture.componentInstance.selectedIds.set(new Set());
    fixture.componentInstance.pageSize.set(10);
    fixture.componentInstance.stickyHeader.set(true);
    fixture.componentInstance.stableLayout.set(true);
    fixture.detectChanges();

    const rows = queryAll('.sgt-row').slice(1);
    expect(rows.length).toBe(10);
    expect(rows[0].querySelector('.sgt-sub')?.textContent?.trim()).toBe(
      'only-host',
    );
    expect(rows[1].querySelector('.sgt-sub')).toBeNull();
    expect(rows[0].querySelector('.sgt-caution')?.textContent).toContain(
      'You would lose access to these devices.',
    );

    getCheckboxes()[0].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedIds().size).toBe(24);
    expect(getCheckboxes()[0].checked).toBeTrue();
  });
});
