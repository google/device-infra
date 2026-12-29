/**
 * @fileoverview Editable and read-only Device discovery section for the 1P
 * single-host configuration dialog v2.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
  viewChildren,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {SSH_DEVICE_TYPE_OPTIONS} from '../../../../../core/constants/host_config_constants';
import {
  DeviceDiscoverySettings,
  ManekiSpec,
  OverSshDevice,
  SelectOption,
} from '../../../../../core/models/host_config_models';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {hasSamePrincipalSet} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';

/** Ordered Maneki detector options pairing 1P display labels with wire values. */
export const MANEKI_DETECTOR_OPTIONS: readonly SelectOption[] = [
  {label: 'Android', value: 'android'},
  {label: 'Roku', value: 'roku'},
  {label: 'RDK', value: 'rdk'},
  {label: 'Raspberry Pi', value: 'raspberry_pi'},
  {label: 'PS4', value: 'ps4'},
  {label: 'PS5', value: 'ps5'},
  {label: 'Xbox', value: 'xbox'},
  {label: 'Generic', value: 'generic'},
];

/** Returns Maneki detector select options, keeping an unknown stored value. */
export function buildManekiTypeOptions(current: string): SelectOption[] {
  const options = [...MANEKI_DETECTOR_OPTIONS];
  if (current && !options.some((opt) => opt.value === current)) {
    options.unshift({label: current, value: current});
  }
  return options;
}

/** Formats a stored Maneki detector wire value for read-only display. */
export function formatManekiTypeLabel(type: string): string {
  const lower = type.trim().toLowerCase();
  const match = MANEKI_DETECTOR_OPTIONS.find(
    (opt) => opt.value === lower || opt.label.toLowerCase() === lower,
  );
  return match ? match.label : type.trim() || 'Generic';
}

/**
 * Returns SSH device type options from `SSH_DEVICE_TYPE_OPTIONS` with the empty
 * option labeled "Not set", preserving any unknown stored value.
 */
export function buildSshTypeOptions(current: string): SelectOption[] {
  const options = SSH_DEVICE_TYPE_OPTIONS.map((opt) =>
    opt.value === '' ? {label: 'Not set', value: ''} : {...opt},
  );
  if (!options.some((opt) => opt.value === current)) {
    options.unshift({label: current, value: current});
  }
  return options;
}

type IdListKey =
  | 'monitoredDeviceUuids'
  | 'testbedUuids'
  | 'miscDeviceUuids'
  | 'overTcpIps';

interface IdListSpec {
  readonly key: IdListKey;
  readonly title: string;
  readonly placeholder: string;
}

const ID_LIST_SPECS: readonly IdListSpec[] = [
  {
    key: 'monitoredDeviceUuids',
    title: 'Monitored devices',
    placeholder: 'Add a device ID',
  },
  {key: 'testbedUuids', title: 'Testbeds', placeholder: 'Add a testbed ID'},
  {
    key: 'miscDeviceUuids',
    title: 'Misc devices',
    placeholder: 'Add a device ID',
  },
  {
    key: 'overTcpIps',
    title: 'Devices over TCP',
    placeholder: 'Add an IP address',
  },
];

interface SshRow {
  readonly id: number;
  readonly ipAddress: string;
  readonly port: string;
  readonly username: string;
  readonly password: string;
  readonly sshDeviceType: string;
  readonly hadPassword: boolean;
  readonly passwordEdited: boolean;
  readonly touched: boolean;
}

interface SshProblem {
  readonly field: 'ipAddress' | 'port';
  readonly immediate: boolean;
  readonly text: string;
}

interface SshRowView extends SshRow {
  readonly options: readonly SelectOption[];
  readonly problem: SshProblem | null;
  readonly message: string;
  readonly ipInvalid: boolean;
  readonly portInvalid: boolean;
}

interface DetectorRow {
  readonly id: number;
  readonly type: string;
  readonly macAddress: string;
  readonly touched: boolean;
}

interface DetectorRowView extends DetectorRow {
  readonly options: readonly SelectOption[];
  readonly problem: string;
  readonly message: string;
}

interface FactRow {
  readonly label: string;
  readonly value: string;
}

const MAX_ID_LENGTH = 128;
const PORT_PATTERN = /^\d+$/;

function getSavedIdList(
  discovery: DeviceDiscoverySettings,
  key: IdListKey,
): readonly string[] {
  switch (key) {
    case 'monitoredDeviceUuids':
      return discovery.monitoredDeviceUuids;
    case 'testbedUuids':
      return discovery.testbedUuids;
    case 'miscDeviceUuids':
      return discovery.miscDeviceUuids;
    case 'overTcpIps':
      return discovery.overTcpIps;
    default: {
      const exhaustive: never = key;
      return exhaustive;
    }
  }
}

function findSshProblem(row: SshRow): SshProblem | null {
  if (!row.ipAddress.trim()) {
    return {
      field: 'ipAddress',
      immediate: false,
      text: 'Enter an IP address, or remove the row.',
    };
  }
  const port = row.port.trim();
  if (port) {
    const num = Number(port);
    if (!PORT_PATTERN.test(port) || num < 1 || num > 65535) {
      return {
        field: 'port',
        immediate: true,
        text: 'Enter a port from 1 to 65535, or leave it empty for 22.',
      };
    }
  }
  return null;
}

function serializeSsh(
  rows: ReadonlyArray<{
    readonly ipAddress: string;
    readonly port: string;
    readonly username: string;
    readonly password: string;
    readonly sshDeviceType: string;
  }>,
): string {
  return JSON.stringify(
    rows.map((r) => [
      r.ipAddress.trim(),
      r.port.trim(),
      r.username.trim(),
      r.password,
      r.sshDeviceType.trim(),
    ]),
  );
}

function serializeDetectors(
  rows: ReadonlyArray<{readonly type: string; readonly macAddress: string}>,
): string {
  return JSON.stringify(
    rows.map((r) => [r.type.trim(), r.macAddress.trim()]),
  );
}

/**
 * Renders the four discovery ID lists (collapsed to None + Add while empty),
 * two-line labeled SSH device rows, and Maneki detector rows, or a read-only
 * definition list when `readOnly` is true.
 */
@Component({
  selector: 'app-host-discovery-form',
  templateUrl: './host_discovery_form.ng.html',
  styleUrl: './host_discovery_form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ConfigPrincipalInputComponent, MatButtonModule, MatIconModule],
})
export class HostDiscoveryFormComponent {
  /** Saved discovery settings seeding the form and defining `isDirty`. */
  readonly discovery = input.required<DeviceDiscoverySettings>();
  /** Whether to render the read-only summary instead of editors. */
  readonly readOnly = input(false);

  private readonly injector = inject(Injector);
  private readonly idInputs =
    viewChildren<ConfigPrincipalInputComponent>('idInput');
  private readonly sshIpInputs =
    viewChildren<ElementRef<HTMLInputElement>>('sshIpInput');
  private readonly sshPortInputs =
    viewChildren<ElementRef<HTMLInputElement>>('sshPortInput');
  private readonly detectorTypeSelects =
    viewChildren<ElementRef<HTMLSelectElement>>('detectorTypeSelect');
  private readonly detectorMacInputs =
    viewChildren<ElementRef<HTMLInputElement>>('detectorMacInput');
  private nextRowId = 0;

  protected readonly idListSpecs = ID_LIST_SPECS;
  protected readonly parseIds = (raw: string): string[] =>
    String(raw || '')
      .split(/[\s,;]+/)
      .map((token) => token.trim())
      .filter(Boolean);
  protected readonly validateId = (value: string): string =>
    value.length > MAX_ID_LENGTH ? 'Use up to 128 characters.' : '';

  protected readonly idValues = linkedSignal<
    DeviceDiscoverySettings,
    ReadonlyMap<IdListKey, readonly string[]>
  >({
    source: this.discovery,
    computation: (saved) =>
      new Map(
        ID_LIST_SPECS.map((spec) => [
          spec.key,
          [...getSavedIdList(saved, spec.key)],
        ]),
      ),
  });

  protected readonly expandedLists = linkedSignal<
    DeviceDiscoverySettings,
    ReadonlySet<IdListKey>
  >({
    source: this.discovery,
    computation: (saved) =>
      new Set(
        ID_LIST_SPECS.filter(
          (spec) => getSavedIdList(saved, spec.key).length > 0,
        ).map((spec) => spec.key),
      ),
  });

  private readonly sshRows = linkedSignal<
    DeviceDiscoverySettings,
    readonly SshRow[]
  >({
    source: this.discovery,
    computation: (saved) => this.toSshRows(saved.overSshDevices),
  });

  private readonly detectorRows = linkedSignal<
    DeviceDiscoverySettings,
    readonly DetectorRow[]
  >({
    source: this.discovery,
    computation: (saved) => this.toDetectorRows(saved.manekiSpecs),
  });

  protected readonly sshViews = computed<readonly SshRowView[]>(() =>
    this.sshRows().map((row) => {
      const problem = findSshProblem(row);
      const shown = problem !== null && (row.touched || problem.immediate);
      return {
        ...row,
        options: buildSshTypeOptions(row.sshDeviceType),
        problem,
        message: shown ? problem.text : '',
        ipInvalid: shown && problem.field === 'ipAddress',
        portInvalid: shown && problem.field === 'port',
      };
    }),
  );

  protected readonly detectorViews = computed<readonly DetectorRowView[]>(() =>
    this.detectorRows().map((row) => {
      const problem = row.macAddress.trim()
        ? ''
        : 'Enter a MAC address, or remove the row.';
      return {
        ...row,
        options: buildManekiTypeOptions(row.type),
        problem,
        message: problem && row.touched ? problem : '',
      };
    }),
  );

  protected readonly readOnlyFacts = computed<readonly FactRow[]>(() => {
    const saved = this.discovery();
    return [
      ...ID_LIST_SPECS.map((spec) => ({
        label: spec.title,
        value: getSavedIdList(saved, spec.key).join(', ') || 'None',
      })),
      {
        label: 'Devices over SSH',
        value:
          saved.overSshDevices.map((d) => d.ipAddress).join(', ') || 'None',
      },
      {
        label: 'Maneki detectors',
        value:
          saved.manekiSpecs
            .map((s) => `${formatManekiTypeLabel(s.type)} ${s.macAddress}`)
            .join(', ') || 'None',
      },
    ];
  });

  private effectiveList(index: number, key: IdListKey): readonly string[] {
    return (
      this.idInputs()[index]?.effectiveValues() ??
      this.idValues().get(key) ??
      []
    );
  }

  /** Current discovery settings in request form. */
  readonly draft = computed<DeviceDiscoverySettings>(() => ({
    monitoredDeviceUuids: [...this.effectiveList(0, 'monitoredDeviceUuids')],
    testbedUuids: [...this.effectiveList(1, 'testbedUuids')],
    miscDeviceUuids: [...this.effectiveList(2, 'miscDeviceUuids')],
    overTcpIps: [...this.effectiveList(3, 'overTcpIps')],
    overSshDevices: this.sshRows().map((row) => {
      const portText = row.port.trim();
      const port = PORT_PATTERN.test(portText) ? Number(portText) : 0;
      const keepHasPassword = row.hadPassword && !row.passwordEdited;
      return {
        ipAddress: row.ipAddress.trim(),
        username: row.username.trim(),
        password: row.password,
        sshDeviceType: row.sshDeviceType,
        ...(port >= 1 && port <= 65535 ? {port} : {}),
        ...(keepHasPassword ? {hasPassword: true} : {}),
      };
    }),
    manekiSpecs: this.detectorRows().map((row) => ({
      type: row.type,
      macAddress: row.macAddress.trim(),
    })),
  }));

  /** Whether any discovery list, SSH row, or Maneki row differs from saved. */
  readonly isDirty = computed(() => {
    const saved = this.discovery();
    const listsDirty = ID_LIST_SPECS.some(
      (spec, i) =>
        !hasSamePrincipalSet(
          this.effectiveList(i, spec.key),
          getSavedIdList(saved, spec.key),
        ),
    );
    if (listsDirty) return true;
    const savedSsh = saved.overSshDevices.map((d) => ({
      ipAddress: d.ipAddress ?? '',
      port: d.port && d.port > 0 ? String(d.port) : '',
      username: d.username ?? '',
      password: d.password ?? '',
      sshDeviceType: d.sshDeviceType ?? '',
    }));
    if (serializeSsh(this.sshRows()) !== serializeSsh(savedSsh)) return true;
    return (
      serializeDetectors(this.detectorRows()) !==
      serializeDetectors(saved.manekiSpecs)
    );
  });

  /** Total number of invalid ID lists, SSH rows, and Maneki rows. */
  readonly problemCount = computed(
    () =>
      this.idInputs().filter((comp) => Boolean(comp.problem())).length +
      this.sshViews().filter((row) => row.problem !== null).length +
      this.detectorViews().filter((row) => Boolean(row.problem)).length,
  );

  /** Commits any pending text in the four ID list inputs. */
  commitPending(): void {
    for (const comp of this.idInputs()) comp.commit();
  }

  /** Marks the first invalid row touched and focuses its offending control. */
  focusFirstProblem(): void {
    const badList = this.idInputs().find((comp) => Boolean(comp.problem()));
    if (badList) {
      badList.focus();
      return;
    }
    const sshIndex = this.sshViews().findIndex((row) => row.problem !== null);
    if (sshIndex >= 0) {
      const target = this.sshViews()[sshIndex];
      this.touchSsh(target.id);
      const field = target.problem?.field ?? 'ipAddress';
      afterNextRender(
        () => {
          const list =
            field === 'port' ? this.sshPortInputs() : this.sshIpInputs();
          list[sshIndex]?.nativeElement.focus();
        },
        {injector: this.injector},
      );
      return;
    }
    const detIndex = this.detectorViews().findIndex((row) =>
      Boolean(row.problem),
    );
    if (detIndex >= 0) {
      this.touchDetector(this.detectorViews()[detIndex].id);
      afterNextRender(
        () => {
          this.detectorMacInputs()[detIndex]?.nativeElement.focus();
        },
        {injector: this.injector},
      );
    }
  }

  /** Restores all discovery inputs to the saved `discovery` baseline. */
  reset(): void {
    const saved = this.discovery();
    const nextMap = new Map<IdListKey, readonly string[]>();
    const nextOpen = new Set<IdListKey>();
    const inputs = this.idInputs();
    ID_LIST_SPECS.forEach((spec, index) => {
      const values = [...getSavedIdList(saved, spec.key)];
      nextMap.set(spec.key, values);
      if (values.length > 0) nextOpen.add(spec.key);
      inputs[index]?.setValues(values);
    });
    this.idValues.set(nextMap);
    this.expandedLists.set(nextOpen);
    this.sshRows.set(this.toSshRows(saved.overSshDevices));
    this.detectorRows.set(this.toDetectorRows(saved.manekiSpecs));
  }

  protected openIdList(key: IdListKey, index: number): void {
    this.expandedLists.update((current) => new Set([...current, key]));
    afterNextRender(
      () => {
        this.idInputs()[index]?.focus();
      },
      {injector: this.injector},
    );
  }

  protected setIdList(key: IdListKey, values: readonly string[]): void {
    this.idValues.update((current) => {
      const next = new Map(current);
      next.set(key, values);
      return next;
    });
  }

  protected addSshRow(): void {
    const id = this.nextRowId++;
    this.sshRows.update((rows) => [
      ...rows,
      {
        id,
        ipAddress: '',
        port: '',
        username: '',
        password: '',
        sshDeviceType: '',
        hadPassword: false,
        passwordEdited: false,
        touched: false,
      },
    ]);
    afterNextRender(
      () => {
        const inputs = this.sshIpInputs();
        inputs[inputs.length - 1]?.nativeElement.focus();
      },
      {injector: this.injector},
    );
  }

  protected patchSsh(
    id: number,
    patch: Partial<
      Pick<
        SshRow,
        'ipAddress' | 'port' | 'username' | 'password' | 'sshDeviceType'
      >
    >,
  ): void {
    const editedPw = patch.password !== undefined;
    this.sshRows.update((rows) =>
      rows.map((row) =>
        row.id === id
          ? {
              ...row,
              ...patch,
              passwordEdited: row.passwordEdited || editedPw,
            }
          : row,
      ),
    );
  }

  protected touchSsh(id: number): void {
    this.sshRows.update((rows) =>
      rows.map((row) =>
        row.id === id && !row.touched ? {...row, touched: true} : row,
      ),
    );
  }

  protected removeSsh(id: number): void {
    this.sshRows.update((rows) => rows.filter((row) => row.id !== id));
  }

  protected addDetectorRow(): void {
    const id = this.nextRowId++;
    this.detectorRows.update((rows) => [
      ...rows,
      {id, type: 'android', macAddress: '', touched: false},
    ]);
    afterNextRender(
      () => {
        const selects = this.detectorTypeSelects();
        selects[selects.length - 1]?.nativeElement.focus();
      },
      {injector: this.injector},
    );
  }

  protected patchDetector(
    id: number,
    patch: Partial<Pick<DetectorRow, 'type' | 'macAddress'>>,
  ): void {
    this.detectorRows.update((rows) =>
      rows.map((row) => (row.id === id ? {...row, ...patch} : row)),
    );
  }

  protected touchDetector(id: number): void {
    this.detectorRows.update((rows) =>
      rows.map((row) =>
        row.id === id && !row.touched ? {...row, touched: true} : row,
      ),
    );
  }

  protected removeDetector(id: number): void {
    this.detectorRows.update((rows) => rows.filter((row) => row.id !== id));
  }

  private toSshRows(list: readonly OverSshDevice[]): SshRow[] {
    return list.map((device) => ({
      id: this.nextRowId++,
      ipAddress: device.ipAddress ?? '',
      port: device.port && device.port > 0 ? String(device.port) : '',
      username: device.username ?? '',
      password: device.password ?? '',
      sshDeviceType: device.sshDeviceType ?? '',
      hadPassword: Boolean(device.hasPassword),
      passwordEdited: false,
      touched: true,
    }));
  }

  private toDetectorRows(list: readonly ManekiSpec[]): DetectorRow[] {
    return list.map((spec) => ({
      id: this.nextRowId++,
      type: spec.type || 'generic',
      macAddress: spec.macAddress ?? '',
      touched: true,
    }));
  }
}
