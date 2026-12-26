import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigCurrentGroupsTableComponent} from './current_groups_table';
import {CurrentGroup} from './current_groups_table_models';

interface ValueGroup extends CurrentGroup {
  readonly value: string;
}

const GROUPS: ValueGroup[] = [
  {
    devices: [
      {deviceId: 'dev-1', hostName: 'host-a'},
      {deviceId: 'dev-2', hostName: 'host-b'},
    ],
    hostCount: 2,
    isUnset: false,
    isActive: false,
    label: 'shared',
    value: 'shared',
  },
  {
    devices: [{deviceId: 'dev-3', hostName: 'host-a'}],
    isUnset: false,
    isActive: true,
    label: 'lab',
    value: 'lab',
  },
  {
    devices: [{deviceId: 'dev-4'}],
    isUnset: true,
    isActive: false,
    label: '',
    value: '',
  },
];

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ConfigCurrentGroupsTableComponent],
  template: `
    <app-config-current-groups-table
      valueHeader="Current pool"
      [groups]="groups"
      [isReadOnly]="isReadOnly()"
      (used)="used.set($event)"
    >
      <ng-template #valueCell let-group>{{ group.value }}</ng-template>
    </app-config-current-groups-table>
  `,
})
class TestHost {
  readonly groups = GROUPS;
  readonly isReadOnly = signal(false);
  readonly used = signal<ValueGroup | undefined>(undefined);
}

describe('ConfigCurrentGroupsTableComponent', () => {
  let fixture: ComponentFixture<TestHost>;
  let el: HTMLElement;

  function rows(): HTMLElement[] {
    return Array.from(el.querySelectorAll<HTMLElement>('tr.cgt-row'));
  }

  beforeEach(() => {
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
    el = fixture.nativeElement as HTMLElement;
  });

  it('shows a group per row with its devices, hosts and value', () => {
    expect(el.querySelector('th')?.textContent?.trim()).toBe('Devices');
    /** The text of the elements with the given class in a row. */
    const texts = (row: HTMLElement, selector: string) =>
      Array.from(row.querySelectorAll(selector), (item) =>
        (item.textContent ?? '').trim(),
      );
    const [group, single, unset] = rows();
    expect(texts(group, '.cgt-more span')).toEqual(['2 devices']);
    expect(texts(group, '.cgt-sub')).toEqual(['on 2 hosts']);
    expect(texts(group, '.cgt-value')).toEqual(['shared']);
    expect(texts(group, '.cgt-use')).toEqual(['Use']);
    expect(texts(single, '.cgt-target')).toEqual(['dev-3']);
    expect(texts(single, '.cgt-sub')).toEqual(['host-a']);
    expect(single.querySelector('.cgt-check')).not.toBeNull();
    expect(texts(unset, '.cgt-static')).toEqual(['Not set']);
    expect(rows()[1].classList).toContain('is-selected');
  });

  it('reports the group whose value the user wants to use', () => {
    rows()[0].querySelector<HTMLButtonElement>('.cgt-pick')!.click();

    expect(fixture.componentInstance.used()).toBe(GROUPS[0]);
  });

  it('lists the devices of a group once it is opened', () => {
    const detail = () => el.querySelector<HTMLElement>('tr.cgt-detail-row')!;
    expect(detail().hidden).toBeTrue();

    const toggle = rows()[0].querySelector<HTMLButtonElement>('.cgt-more')!;
    toggle.focus();
    toggle.click();
    fixture.detectChanges();
    expect(document.activeElement).toBe(toggle);

    expect(detail().hidden).toBeFalse();
    expect(
      Array.from(detail().querySelectorAll('.cgt-target-item'), (item) =>
        Array.from(item.children, (child) => child.textContent?.trim()),
      ),
    ).toEqual([
      ['dev-1', 'host-a'],
      ['dev-2', 'host-b'],
    ]);
  });

  it('shows the values without the Use action when read-only', () => {
    fixture.componentInstance.isReadOnly.set(true);
    fixture.detectChanges();

    expect(el.querySelector('.cgt-pick')).toBeNull();
    expect(rows()[0].textContent).toContain('shared');
    expect(rows()[1].classList).not.toContain('is-selected');
  });
});
