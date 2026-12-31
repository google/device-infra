/**
 * @fileoverview Displays devices or hosts that cannot be updated in 1P config
 * dialogs, grouped by reason and by the owner set or host that can act on them.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  linkedSignal,
  model,
  output,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {
  ConfigBlockedGroup,
  ConfigBlockedReason,
} from '../../../../core/models/device_config_models';
import {CommonParamsService} from '../../../../core/services/common_params_service';
import {buildQueryString, isHttpUrl} from '../../../../core/utils/url_utils';
import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from '../config_format_utils';
import {ConfigCopyListButtonComponent} from '../copy_list_button/copy_list_button';
import {
  ConfigListPagerComponent,
  initialPageCount,
} from '../list_pager/list_pager';

const FIRST_ROWS = 5;
const COPY_ALL_THRESHOLD = 10;

type ReasonCopy = readonly [title: string, guidance: string];

const DEVICE_REASONS = new Map<ConfigBlockedReason, ReasonCopy>([
  [
    'CONFIG_BLOCKED_REASON_NO_PERMISSION',
    [
      'You aren\u2019t an owner',
      'Ask an owner to make this change or to add you.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION',
    [
      'You aren\u2019t a host admin',
      'This network has a password, so only host admins can apply it. Ask one to apply it or to add you.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
    [
      'Configured on the host',
      'All devices on the host share one configuration. Change it there.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
    [
      'Managed by Config Pusher',
      'Change these devices in their lab\u2019s Config Pusher files.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID',
    [
      'Device ID can change',
      'These devices use their host\u2019s default device config. Change it there.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST',
    [
      'Same device ID on another host',
      'Another host reports this ID too and controls its configuration.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_NOT_REPORTED',
    [
      'Not reported by any host',
      'Check that the device is connected, then search again.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID',
    [
      'Device ID can\u2019t be configured',
      'The ID has characters that the configuration service doesn\u2019t accept.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_LOAD_FAILED',
    [
      'Couldn\u2019t be checked',
      'The configuration of these devices or their hosts didn\u2019t load.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_PRINCIPAL_LIMIT',
    [
      'Too many owners and executors',
      'A device can have up to 100 in total.',
    ],
  ],
]);

const HOST_REASONS = new Map<ConfigBlockedReason, ReasonCopy>([
  [
    'CONFIG_BLOCKED_REASON_NO_PERMISSION',
    [
      'You aren\u2019t a host admin',
      'Ask a host admin to make this change or to add you.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
    [
      'Managed by Config Pusher',
      'Change these hosts in their lab\u2019s Config Pusher files.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_NOT_REPORTED',
    [
      'No report from the lab server',
      'Check that the lab server is running on the host, then search again.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_LOAD_FAILED',
    [
      'Couldn\u2019t be checked',
      'The configuration of these hosts didn\u2019t load.',
    ],
  ],
  [
    'CONFIG_BLOCKED_REASON_PRINCIPAL_LIMIT',
    [
      'Too many host admins and executors',
      'A host can have up to 100 in total, counting the executors in its device config.',
    ],
  ],
]);

const FALLBACK_REASON: ReasonCopy = ['Can\u2019t be updated', ''];

const HOST_GROUPED_REASONS = new Set<ConfigBlockedReason>([
  'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
  'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
  'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID',
  'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST',
]);

interface BlockedRowLink {
  readonly label: string;
  readonly href: string;
  readonly ariaLabel: string;
}

interface BlockedRow {
  readonly key: string;
  readonly lead: string;
  readonly leadTitle: string | null;
  readonly ids: readonly string[];
  readonly idsText: string;
  readonly showCopy: boolean;
  readonly copyLabel: string;
  readonly copyAriaLabel: string;
  readonly link?: BlockedRowLink;
}

interface BlockedSection {
  readonly reason: ConfigBlockedReason;
  readonly title: string;
  readonly guidance: string;
  readonly countText: string;
  readonly isLoadFailed: boolean;
  readonly rows: readonly BlockedRow[];
}

interface BlockedSectionView extends BlockedSection {
  readonly visibleCount: number;
  readonly visibleRows: readonly BlockedRow[];
}

/** Returns the total number of blocked devices or hosts across `groups`. */
export function countBlockedTargets(
  groups: readonly ConfigBlockedGroup[],
): number {
  return groups.reduce(
    (sum, group) =>
      sum + (group.devices?.length ?? 0) + (group.hostNames?.length ?? 0),
    0,
  );
}

/**
 * Renders blocked configuration targets as a neutral collapsible disclosure,
 * an all-blocked view, or bare paged rows for a single-reason dialog.
 */
@Component({
  selector: 'app-config-blocked-targets',
  templateUrl: './blocked_targets.ng.html',
  styleUrl: './blocked_targets.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigCopyListButtonComponent,
    ConfigListPagerComponent,
    MatButtonModule,
    MatIconModule,
    NgTemplateOutlet,
  ],
  host: {'[hidden]': 'totalCount() === 0'},
})
export class ConfigBlockedTargetsComponent {
  /** Blocked target groups returned by ConfigService. */
  readonly groups = input.required<readonly ConfigBlockedGroup[]>();
  /** Target entity kind. */
  readonly noun = input<'device' | 'host'>('device');
  /** Total number of targets the user selected, used in the default heading. */
  readonly selectedCount = input(0);
  /** Presentation mode: disclosure, full all-blocked body, or bare rows. */
  readonly variant = input<'disclosure' | 'all-blocked' | 'rows'>(
    'disclosure',
  );
  /** Optional heading overriding the default disclosure sentence. */
  readonly heading = input('');
  /** Whether to show a Try again button on LOAD_FAILED sections. */
  readonly canRetry = input(false);
  /** Whether the disclosure is expanded. */
  readonly open = model(false);
  /** Emits when the user clicks Try again on a LOAD_FAILED section. */
  readonly retry = output<void>();

  private readonly commonParamsService = inject(CommonParamsService);
  protected readonly firstRows = FIRST_ROWS;
  protected readonly contentId = inject(_IdGenerator).getId('config-blocked-');

  protected readonly word = computed(() =>
    this.noun() === 'host' ? 'host name' : 'device ID',
  );

  protected readonly allIds = computed(() => {
    const isHost = this.noun() === 'host';
    return this.groups().flatMap((group) =>
      isHost
        ? (group.hostNames ?? [])
        : (group.devices ?? []).map((device) => device.deviceId),
    );
  });

  protected readonly totalCount = computed(() => this.allIds().length);

  private readonly resolvedSelectedCount = computed(() =>
    this.selectedCount() > 0 ? this.selectedCount() : this.totalCount(),
  );

  protected readonly copyAllLabel = computed(() => {
    const count = this.totalCount();
    if (count <= COPY_ALL_THRESHOLD) return '';
    return `Copy all ${formatCountedNoun(count, this.word())}`;
  });

  protected readonly disclosureHeading = computed(() => {
    const custom = this.heading();
    if (custom) return custom;
    const noun = this.noun();
    const selected = this.resolvedSelectedCount();
    if (selected === 1) return `The selected ${noun} can\u2019t be updated`;
    return (
      `${formatCount(this.totalCount())} of ${formatCount(selected)} ` +
      `selected ${noun}s can\u2019t be updated`
    );
  });

  private readonly sections = computed<readonly BlockedSection[]>(() =>
    buildSections(
      this.groups(),
      this.noun(),
      this.commonParamsService.getCommonParams(),
    ),
  );

  protected readonly allBlockedTitle = computed(() => {
    const noun = this.noun();
    const selected = this.resolvedSelectedCount();
    const what =
      selected === 1
        ? `the selected ${noun}`
        : `the ${formatCount(selected)} selected ${noun}s`;
    const onlyLoad = this.sections().every((section) => section.isLoadFailed);
    if (onlyLoad) return `Couldn\u2019t check ${what}.`;
    return selected === 1
      ? `The selected ${noun} can\u2019t be updated.`
      : `None of ${what} can be updated.`;
  });

  private readonly visibleCounts = linkedSignal<
    readonly BlockedSection[],
    ReadonlyMap<ConfigBlockedReason, number>
  >({
    source: this.sections,
    computation: (sections) =>
      new Map(
        sections.map((section) => [
          section.reason,
          initialPageCount(section.rows.length, FIRST_ROWS),
        ]),
      ),
  });

  protected readonly sectionViews = computed<readonly BlockedSectionView[]>(
    () => {
      const counts = this.visibleCounts();
      return this.sections().map((section) => {
        const visibleCount =
          counts.get(section.reason) ??
          initialPageCount(section.rows.length, FIRST_ROWS);
        return {
          ...section,
          visibleCount,
          visibleRows: section.rows.slice(0, visibleCount),
        };
      });
    },
  );

  protected toggle(): void {
    this.open.update((current) => !current);
  }

  protected setVisibleCount(reason: ConfigBlockedReason, count: number): void {
    this.visibleCounts.update((current) => {
      const next = new Map(current);
      next.set(reason, count);
      return next;
    });
  }
}

function buildSections(
  groups: readonly ConfigBlockedGroup[],
  noun: 'device' | 'host',
  commonParams: Readonly<Record<string, string>>,
): BlockedSection[] {
  const byReason = new Map<ConfigBlockedReason, ConfigBlockedGroup[]>();
  for (const group of groups) {
    const bucket = byReason.get(group.reason) ?? [];
    bucket.push(group);
    byReason.set(group.reason, bucket);
  }

  const copyTable = noun === 'host' ? HOST_REASONS : DEVICE_REASONS;
  const sections: BlockedSection[] = [];
  for (const [reason, reasonGroups] of byReason) {
    const {rows, itemCount} = buildRows({
      reason,
      groups: reasonGroups,
      noun,
      commonParams,
    });
    if (itemCount === 0) continue;
    const [title, guidance] = copyTable.get(reason) ?? FALLBACK_REASON;
    sections.push({
      reason,
      title,
      guidance,
      countText: formatCountedNoun(itemCount, noun),
      isLoadFailed: reason === 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
      rows,
    });
  }
  const volatileIndex = sections.findIndex(
    (section) => section.reason === 'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID',
  );
  if (volatileIndex >= 0) {
    let lastPriorIndex = -1;
    for (let i = volatileIndex + 1; i < sections.length; i++) {
      const reason = sections[i].reason;
      if (
        reason === 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER' ||
        reason === 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG'
      ) {
        lastPriorIndex = i;
      }
    }
    if (lastPriorIndex > volatileIndex) {
      const [volatile] = sections.splice(volatileIndex, 1);
      sections.splice(lastPriorIndex, 0, volatile);
    }
  }
  return sections;
}

interface MutableRow {
  readonly key: string;
  readonly lead: string;
  readonly leadTitle: string | null;
  readonly copy: boolean;
  readonly isHostRow: boolean;
  readonly who: readonly string[];
  link?: BlockedRowLink;
  readonly ids: string[];
}

interface BuildRowsOptions {
  readonly reason: ConfigBlockedReason;
  readonly groups: readonly ConfigBlockedGroup[];
  readonly noun: 'device' | 'host';
  readonly commonParams: Readonly<Record<string, string>>;
}

function buildRows({
  reason,
  groups,
  noun,
  commonParams,
}: BuildRowsOptions): {rows: BlockedRow[]; itemCount: number} {
  const isHost = noun === 'host';
  const byKey = new Map<string, MutableRow>();
  let itemCount = 0;

  const getOrCreate = (key: string, create: () => Omit<MutableRow, 'ids'>) => {
    const existing = byKey.get(key);
    if (existing) return existing;
    const created: MutableRow = {...create(), ids: []};
    byKey.set(key, created);
    return created;
  };

  for (const group of groups) {
    const managingHost = group.managingHostName?.trim() ?? '';
    const items = isHost
      ? (group.hostNames ?? []).map((id) => ({id, host: id}))
      : (group.devices ?? []).map((device) => ({
          id: device.deviceId,
          host:
            managingHost ||
            (reason === 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST'
              ? ''
              : (device.hostName?.trim() ?? '')),
        }));
    const sortedContacts = [...(group.contacts ?? [])].sort();
    const sourceUrl = group.configSourceUrl?.trim() ?? '';

    for (const item of items) {
      itemCount++;
      if (reason === 'CONFIG_BLOCKED_REASON_NO_PERMISSION') {
        const key = sortedContacts.join('\n');
        const emptyLead = isHost ? 'No host admin listed' : 'No owner listed';
        const row = getOrCreate(key, () => ({
          key,
          lead: sortedContacts.length
            ? `${isHost ? 'Admins:' : 'Owned by'} ${formatNames(sortedContacts)}`
            : emptyLead,
          leadTitle: sortedContacts.length ? sortedContacts.join(', ') : null,
          copy: true,
          isHostRow: false,
          who: sortedContacts,
        }));
        row.ids.push(item.id);
      } else if (reason === 'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION') {
        const key = sortedContacts.join('\n');
        const row = getOrCreate(key, () => ({
          key,
          lead: sortedContacts.length
            ? `Host admins: ${formatNames(sortedContacts)}`
            : 'No host admin listed',
          leadTitle: sortedContacts.length ? sortedContacts.join(', ') : null,
          copy: true,
          isHostRow: false,
          who: sortedContacts,
        }));
        row.ids.push(item.id);
      } else if (HOST_GROUPED_REASONS.has(reason)) {
        if (item.host) {
          const row = getOrCreate(item.host, () => ({
            key: item.host,
            lead: item.host,
            leadTitle: null,
            copy: !isHost,
            isHostRow: true,
            who: [],
          }));
          row.link ??= buildHostRowLink({
            reason,
            host: item.host,
            sourceUrl,
            commonParams,
          });
          if (!isHost) row.ids.push(item.id);
        } else {
          const row = getOrCreate('', () => ({
            key: '',
            lead: '',
            leadTitle: null,
            copy: !isHost,
            isHostRow: false,
            who: [],
          }));
          if (!isHost) row.ids.push(item.id);
        }
      } else {
        const row = getOrCreate('all', () => ({
          key: 'all',
          lead: '',
          leadTitle: null,
          copy: true,
          isHostRow: false,
          who: [],
        }));
        row.ids.push(item.id);
      }
    }
  }

  const word = isHost ? 'host name' : 'device ID';
  const copyLabel = isHost ? 'Copy names' : 'Copy IDs';
  const rows = [...byKey.values()]
    .sort((a, b) => b.ids.length - a.ids.length)
    .map((row): BlockedRow => {
      let whose = '';
      if (row.who.length > 0) {
        if (reason === 'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION') {
          whose = ` with host admins ${formatNames(row.who)}`;
        } else {
          whose = isHost
            ? ` with admins ${formatNames(row.who)}`
            : ` owned by ${formatNames(row.who)}`;
        }
      } else if (row.isHostRow && row.lead) {
        whose = ` on ${row.lead}`;
      }
      return {
        key: row.key,
        lead: row.lead,
        leadTitle: row.leadTitle,
        ids: row.ids,
        idsText: formatNames(row.ids, 2),
        showCopy: row.copy && row.ids.length > 0,
        copyLabel,
        copyAriaLabel: `Copy ${formatCountedNoun(row.ids.length, word)}${whose}`,
        link: row.link,
      };
    });
  return {rows, itemCount};
}

interface HostRowLinkOptions {
  readonly reason: ConfigBlockedReason;
  readonly host: string;
  readonly sourceUrl: string;
  readonly commonParams: Readonly<Record<string, string>>;
}

function buildHostRowLink({
  reason,
  host,
  sourceUrl,
  commonParams,
}: HostRowLinkOptions): BlockedRowLink | undefined {
  if (reason === 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER') {
    if (!isHttpUrl(sourceUrl)) return undefined;
    return {
      label: 'Open files',
      href: sourceUrl,
      ariaLabel: `Open Config Pusher files for ${host}`,
    };
  }
  let section = 'auto';
  if (reason === 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG') {
    section = 'shared';
  } else if (reason === 'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID') {
    section = 'defaults';
  }
  const params: Record<string, string> = {
    ...commonParams,
    'open_config': section,
  };
  delete params['is_embedded_mode'];
  const query = buildQueryString(params);
  return {
    label: 'Open host',
    href: `/hosts/${encodeURIComponent(host)}${query}`,
    ariaLabel: `Open host ${host}`,
  };
}
