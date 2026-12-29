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
      [groups]="groups()"
      [isReadOnly]="isReadOnly()"
      [pageSize]="pageSize()"
      [stickyHeader]="stickyHeader()"
      [stableLayout]="stableLayout()"
      (used)="used.set($event)"
    >
      <ng-template #valueCell let-group>{{ group.value }}</ng-template>
    </app-config-current-groups-table>
  `,
})
class TestHost {
  readonly groups = signal<readonly ValueGroup[]>(GROUPS);
  readonly isReadOnly = signal(false);
  readonly pageSize = signal<number | null>(null);
  readonly stickyHeader = signal(false);
  readonly stableLayout = signal(false);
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

  it('renders hideUse rows statically and reserves the Use slot only in editable stable mode', () => {
    fixture.componentInstance.groups.set([
      {
        devices: [{deviceId: 'dev-1', hostName: 'host-a'}],
        isUnset: false,
        isActive: true,
        hideUse: true,
        label: 'a, b',
        value: 'a, b',
      },
      GROUPS[0],
    ]);
    fixture.detectChanges();

    const hiddenRow = rows()[0];
    expect(hiddenRow.querySelector('.cgt-pick')).toBeNull();
    expect(
      hiddenRow.querySelector('.cgt-static .cgt-value')?.textContent?.trim(),
    ).toBe('a, b');
    expect(hiddenRow.classList).not.toContain('is-selected');
    expect(hiddenRow.querySelector('.cgt-use-slot')).toBeNull();
    expect(rows()[1].querySelector('.cgt-pick')).not.toBeNull();

    fixture.componentInstance.stableLayout.set(true);
    fixture.detectChanges();

    const slot = rows()[0].querySelector('.cgt-use-slot');
    expect(slot).not.toBeNull();
    expect(slot?.getAttribute('aria-hidden')).toBe('true');
    expect(slot?.textContent?.trim()).toBe('');

    fixture.componentInstance.isReadOnly.set(true);
    fixture.detectChanges();

    expect(rows()[0].querySelector('.cgt-use-slot')).toBeNull();
  });

  it('pages groups and shows single-host subtitles and fixed Use slot in stable mode', () => {
    const many: ValueGroup[] = Array.from({length: 12}, (_, i) => ({
      devices: [
        {deviceId: `d-${i}a`, hostName: 'host-same'},
        {deviceId: `d-${i}b`, hostName: 'host-same'},
      ],
      hostCount: 1,
      isUnset: false,
      isActive: i === 0,
      label: `v-${i}`,
      value: `v-${i}`,
    }));
    fixture.componentInstance.groups.set(many);
    fixture.componentInstance.pageSize.set(10);
    fixture.componentInstance.stickyHeader.set(true);
    fixture.componentInstance.stableLayout.set(true);
    fixture.detectChanges();

    expect(rows().length).toBe(10);
    expect(rows()[0].querySelector('.cgt-sub')?.textContent?.trim()).toBe(
      'host-same',
    );
    expect(rows()[0].querySelector('.cgt-use-slot .cgt-check')).not.toBeNull();
    expect(rows()[1].querySelector('.cgt-use-slot .cgt-use')).not.toBeNull();
    expect(el.textContent).toContain('Show 2 more');

    const showMore = Array.from(el.querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Show 2 more'),
    );
    showMore?.click();
    fixture.detectChanges();
    expect(rows().length).toBe(12);

    fixture.componentInstance.groups.set(
      many.map((group, i) => ({...group, isActive: i === 1})),
    );
    fixture.detectChanges();
    expect(rows().length).toBe(12);

    fixture.componentInstance.groups.set(
      many.map((group, i) => ({
        ...group,
        devices: [{deviceId: `x-${i}a`, hostName: 'host-same'}],
      })),
    );
    fixture.detectChanges();
    expect(rows().length).toBe(10);
  });
});
