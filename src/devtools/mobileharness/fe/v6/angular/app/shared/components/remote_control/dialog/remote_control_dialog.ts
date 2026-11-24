import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  NgZone,
  signal,
} from '@angular/core';
import {takeUntilDestroyed, toSignal} from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
} from '@angular/forms';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatSelectModule} from '@angular/material/select';
import {MatSliderModule} from '@angular/material/slider';
import {MatTooltipModule} from '@angular/material/tooltip';
import {
  DeviceProxyType,
  DeviceRemoteControlConfig,
  RemoteControlDevicesRequest,
  RunAsCandidate,
  RunAsCandidateType,
  SubDeviceEligibilityResult,
} from '@deviceinfra/app/core/models/host_overview';
import {filter, map} from 'rxjs/operators';
import {
  PROXY_TYPE_LABELS,
  RemoteControlDeviceInfo,
  RemoteControlDialogData,
} from '../remote_control.types';
import {RcNotice} from './rc_notice';

const MIN_DURATION_MINUTES = 10;
const DEFAULT_DURATION_MINUTES = 180;
const DURATION_CHIPS: readonly number[] = [60, 120, 180, 360, 720];
const DURATION_CHIPS_SHORT: readonly number[] = [30, 60, 90, 120, 180];

type VideoResolution = NonNullable<
  RemoteControlDevicesRequest['videoResolution']
>;

/** Internal state representation for a device row in the dialog. */
export interface DeviceListItem {
  readonly summary: RemoteControlDeviceInfo;
  readonly requestDeviceId: string;
  readonly isEligible: boolean;
  readonly skipReason: string;
  readonly runAsOptions: readonly RunAsCandidate[];
  readonly runAsTooltipByName: Readonly<Record<string, string>>;
  readonly subDevices: readonly SubDeviceEligibilityResult[];
  readonly readySubDeviceCount: number;
  readonly subDeviceSkippedWarning: string;
}

/** Stream quality options for the segmented control. */
const VIDEO_RESOLUTION_OPTIONS: ReadonlyArray<{
  readonly value: VideoResolution;
  readonly label: string;
}> = [
  {value: 'DEFAULT', label: 'Default'},
  {value: 'HIGH', label: 'High'},
  {value: 'LOW', label: 'Low'},
];

/** Material icon for each Run as candidate type. */
const RUN_AS_CANDIDATE_ICONS: Partial<
  Record<RunAsCandidateType, 'person' | 'group'>
> = {
  [RunAsCandidateType.USER]: 'person',
  [RunAsCandidateType.GROUP]: 'group',
};

/**
 * Dialog for configuring and starting a remote control session in one step.
 * Handles target device readiness, Run as identity, duration, optional build
 * flashing with inline warnings, and advanced proxy/stream settings.
 */
@Component({
  selector: 'app-remote-control-dialog',
  imports: [
    NgTemplateOutlet,
    ReactiveFormsModule,
    MatDialogModule,
    MatIconModule,
    MatSelectModule,
    MatSliderModule,
    MatTooltipModule,
    RcNotice,
  ],
  templateUrl: './remote_control_dialog.ng.html',
  styleUrl: './remote_control_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RemoteControlDialog {
  private readonly dialogRef = inject(MatDialogRef<RemoteControlDialog>);
  private readonly data = inject<RemoteControlDialogData>(MAT_DIALOG_DATA);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);
  private readonly ngZone = inject(NgZone);

  /** The selected devices in display order: ready ones first, then skipped. */
  readonly deviceList = signal<readonly DeviceListItem[]>(
    this.buildDeviceList(),
  );

  /** Run as options accepted by every ready device, in backend order. */
  readonly globalRunAsOptions: readonly RunAsCandidate[] =
    this.data.sessionOptions.commonRunAsOptions;

  protected readonly globalRunAsTooltipByName: Readonly<
    Record<string, string>
  > = buildRunAsTooltipMap(this.globalRunAsOptions);

  /** Proxy types supported by every ready device, in backend proto order. */
  readonly commonProxyModes: readonly DeviceProxyType[] = Array.from(
    new Set(
      this.data.sessionOptions.commonProxyTypes.filter(
        (p) => p !== DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
      ),
    ),
  );

  /** Maximum session duration in hours from the backend. */
  protected readonly maxDurationHours =
    this.data.sessionOptions.maxDurationHours;

  protected readonly maxDurationMinutes = this.maxDurationHours * 60;

  private readonly initialDurationMinutes = Math.max(
    MIN_DURATION_MINUTES,
    Math.min(DEFAULT_DURATION_MINUTES, this.maxDurationMinutes),
  );

  protected readonly readyDevices = computed(() =>
    this.deviceList().filter((item) => item.isEligible),
  );

  protected readonly eligibleSubDevices = computed(() =>
    this.deviceList()
      .flatMap((d) => d.subDevices)
      .filter((s) => s.isEligible),
  );

  /**
   * Selected Run as value per device ID (empty string means Default). Every
   * device row has an entry.
   */
  private readonly runAsByDevice = signal<Readonly<Record<string, string>>>(
    this.buildInitialRunAsMap(),
  );

  /** The `[hr | min]` boxes. A number input gives `null` while it is empty. */
  protected readonly durationHoursControl = this.fb.control<number | null>(
    Math.floor(this.initialDurationMinutes / 60),
  );
  protected readonly durationMinutesControl = this.fb.control<number | null>(
    this.initialDurationMinutes % 60,
  );

  // Quoted keys prevent JSCompiler property renaming from breaking
  // formControlName and formGroupName bindings.
  readonly form = this.fb.group({
    // Written only by `updateDuration()`, which keeps it in the allowed range.
    'durationMinutes': this.fb.nonNullable.control(this.initialDurationMinutes),
    'enableFlash': this.fb.nonNullable.control(false),
    // Enabled only while `enableFlash` is on, so that empty flash fields do not
    // invalidate the form when nothing is flashed.
    'flash': this.fb.group({
      // The ready sub-device to flash, or empty when the dialog has none. One
      // is selected when flashing is switched on and the choice cannot be
      // cleared, so the control needs no validator.
      'subDeviceId': this.fb.nonNullable.control(''),
      'branch': this.fb.nonNullable.control('', [requiredTrimmed]),
      'buildId': this.fb.nonNullable.control('', [requiredTrimmed]),
      'target': this.fb.nonNullable.control('', [requiredTrimmed]),
    }),
    'proxyType': this.fb.nonNullable.control<DeviceProxyType>(
      DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
    ),
    'videoResolution': this.fb.nonNullable.control<VideoResolution>('DEFAULT'),
    'limitVideoSize': this.fb.nonNullable.control(false),
  });

  /**
   * The form value, including the `flash` group while it is disabled. State
   * derived from what the user entered reads this signal.
   */
  private readonly formValue = toSignal(
    this.form.valueChanges.pipe(map(() => this.form.getRawValue())),
    {initialValue: this.form.getRawValue()},
  );

  /**
   * Changes on every form event. State derived from what the form value does
   * not carry (validity, touched and dirty) reads this signal first, then the
   * controls.
   */
  private readonly formEvents = toSignal(this.form.events);

  readonly showAdvancedSettings = signal(false);
  readonly subDevicesExpanded = signal(
    this.deviceList().some((item) => item.subDevices.length > 0),
  );
  private readonly startingSession = signal(false);
  private readonly currentTime = signal(Date.now());

  protected readonly PROXY_TYPE_LABELS = PROXY_TYPE_LABELS;
  protected readonly DeviceProxyType = DeviceProxyType;
  protected readonly RUN_AS_CANDIDATE_ICONS = RUN_AS_CANDIDATE_ICONS;
  protected readonly videoResolutionOptions = VIDEO_RESOLUTION_OPTIONS;

  protected readonly isMultiDevice = computed(
    () => this.deviceList().length > 1,
  );

  /** Whether the dialog targets one testbed rather than its sub-device. */
  protected readonly isTestbedTarget = computed(() => {
    const list = this.deviceList();
    return (
      !this.data.isSubDevice &&
      list.length === 1 &&
      (list[0].subDevices.length > 0 || list[0].summary.isTestbed)
    );
  });

  /** Names what the session runs on and where, such as `2 devices on host`. */
  readonly dialogSubtitle = computed(() => {
    const count = this.deviceList().length;
    let target = `${count} devices`;
    if (count === 1) {
      target = this.isTestbedTarget() ? '1 testbed' : '1 device';
    }
    return `${target} on ${this.data.hostName}`;
  });

  /** The Run as values of the ready devices, in row order. */
  private readonly readyRunAsValues = computed(() =>
    this.readyDevices().map((item) => this.runAsFor(item.summary.id)),
  );

  /**
   * The value Run all as shows: the one Run as value all ready devices use,
   * when it is Default or a common identity. Undefined when the ready devices
   * use different values or one that Run all as does not offer.
   */
  protected readonly sharedRunAs = computed(() => {
    const values = this.readyRunAsValues();
    const first = values[0];
    if (first === undefined || values.some((value) => value !== first)) {
      return undefined;
    }
    return first === '' ||
      this.globalRunAsOptions.some((option) => option.name === first)
      ? first
      : undefined;
  });

  /** Whether several ready devices have no Run as value Run all as can show. */
  private readonly hasMixedRunAs = computed(
    () =>
      this.readyRunAsValues().length > 1 && this.sharedRunAs() === undefined,
  );

  /**
   * Whether the user sets Run as on each device row instead of with Run all
   * as. Turns on when the rows start to differ and then stays on until the
   * user switches back with Use same for all.
   */
  readonly runAsPerDevice = linkedSignal<boolean, boolean>({
    source: this.hasMixedRunAs,
    computation: (mixed, previous) => mixed || (previous?.value ?? false),
  });

  readonly isAllDefaultIdentities = computed(() => {
    const ready = this.readyDevices();
    return ready.length > 0 && ready.every((d) => d.runAsOptions.length === 0);
  });

  protected readonly showRunAsBar = computed(
    () => this.readyDevices().length > 1,
  );

  protected readonly canFollowRunAllAs = computed(
    () => this.showRunAsBar() && this.globalRunAsOptions.length > 0,
  );

  protected readonly isPerDeviceRunAs = computed(
    () => !this.canFollowRunAllAs() || this.runAsPerDevice(),
  );

  protected readonly showRowRunAsPickers = computed(() => {
    if (!this.showRunAsBar()) {
      return true;
    }
    return !this.isAllDefaultIdentities() && this.isPerDeviceRunAs();
  });

  readonly runAsBarStatusText = computed(() => {
    if (!this.canFollowRunAllAs()) {
      return 'No shared identity across devices';
    }
    return this.hasMixedRunAs()
      ? 'Using different identities per device'
      : 'Setting Run as per device';
  });

  readonly durationChips: ReadonlyArray<{label: string; value: number}> = (this
    .maxDurationHours <= 3
    ? DURATION_CHIPS_SHORT
    : DURATION_CHIPS
  )
    .filter((m) => m <= this.maxDurationMinutes)
    .map((m) => ({
      label: formatChipDuration(m),
      value: m,
    }));

  protected readonly durationMinutes = computed(
    () => this.formValue()['durationMinutes'],
  );

  protected readonly endTime = computed(() => {
    const now = this.currentTime();
    const endDate = new Date(now + this.durationMinutes() * 60000);
    const timeStr = endDate.toLocaleTimeString([], {
      hour: 'numeric',
      minute: '2-digit',
    });
    if (endDate.getDate() !== new Date(now).getDate()) {
      return `Ends at Tomorrow, ${timeStr}`;
    }
    return `Ends at ${timeStr}`;
  });

  protected readonly flashEnabled = computed(
    () => this.formValue()['enableFlash'],
  );

  readonly missingBuildFieldsMessage = computed(() => {
    if (!this.flashEnabled()) {
      return '';
    }
    const flash = this.formValue()['flash'];
    const missing: string[] = [];
    if (!flash['branch'].trim()) {
      missing.push('branch');
    }
    if (!flash['buildId'].trim()) {
      missing.push('build ID');
    }
    if (!flash['target'].trim()) {
      missing.push('target');
    }
    return missing.length > 0
      ? `Enter a ${joinWithAnd(missing)} to flash.`
      : '';
  });

  /** Whether each build field is invalid and the user interacted with it. */
  readonly flashFieldInvalid = computed(() => {
    this.formEvents();
    const flash = this.form.controls['flash'].controls;
    const isInvalid = (control: AbstractControl) =>
      control.invalid && (control.dirty || control.touched);
    return {
      branch: isInvalid(flash['branch']),
      buildId: isInvalid(flash['buildId']),
      target: isInvalid(flash['target']),
    };
  });

  /** Whether the user left a build field empty after interacting with it. */
  readonly hasTouchedMissingBuildField = computed(() => {
    const invalid = this.flashFieldInvalid();
    return invalid.branch || invalid.buildId || invalid.target;
  });

  readonly flashWarningMessage = computed(() => {
    if (!this.flashEnabled()) {
      return '';
    }
    if (this.eligibleSubDevices().length > 0) {
      const targetSubId = this.formValue()['flash']['subDeviceId'];
      return `Flashing replaces the current build on ${targetSubId} before the session starts.`;
    }
    const ready = this.readyDevices();
    if (ready.length === 0) {
      return '';
    }
    if (ready.length === 1) {
      return `Flashing replaces the current build on ${ready[0].summary.id} before the session starts.`;
    }
    return `Flashing replaces the current build on ${ready.length} devices before the sessions start.`;
  });

  readonly skippedDevicesWarningMessage = computed(() => {
    const total = this.deviceList().length;
    const ready = this.readyDevices().length;
    const skipped = total - ready;
    if (total <= 1 || ready === 0 || skipped === 0) {
      return '';
    }
    const readyPhrase =
      ready === 1
        ? 'The session starts on the ready one.'
        : `Sessions start on the ${ready} ready ones.`;
    return `${skipped} of ${total} devices will be skipped. ${readyPhrase}`;
  });

  protected readonly videoResolution = computed(
    () => this.formValue()['videoResolution'],
  );

  readonly isAdvancedCustomized = computed(() => {
    const value = this.formValue();
    return (
      value['proxyType'] !== DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED ||
      value['videoResolution'] !== 'DEFAULT' ||
      value['limitVideoSize']
    );
  });

  readonly advancedSummary = computed(() => {
    const value = this.formValue();
    const proxy = value['proxyType'];
    const res = value['videoResolution'];

    const overrides: string[] = [];
    if (proxy !== DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED) {
      overrides.push(`${PROXY_TYPE_LABELS[proxy] ?? 'Custom'} proxy`);
    }
    if (res !== 'DEFAULT') {
      const label =
        VIDEO_RESOLUTION_OPTIONS.find((opt) => opt.value === res)?.label ?? res;
      overrides.push(`${label} quality`);
    }
    if (value['limitVideoSize']) {
      overrides.push('1024px cap');
    }
    return overrides.length === 0
      ? 'Connection proxy and stream quality'
      : overrides.join(', ');
  });

  readonly canStartSession = computed(() => {
    this.formEvents();
    return (
      !this.startingSession() &&
      this.readyDevices().length > 0 &&
      this.form.valid
    );
  });

  readonly primaryButtonLabel = computed(() => {
    const readyCount = this.readyDevices().length;
    if (readyCount === 0) {
      return 'Start session';
    }

    const isMulti = this.isMultiDevice();

    if (this.flashEnabled()) {
      return isMulti
        ? `Flash and start ${readyCount} session${readyCount === 1 ? '' : 's'}`
        : 'Flash and start session';
    }

    if (isMulti) {
      return `Start ${readyCount} session${readyCount === 1 ? '' : 's'}`;
    }

    // A testbed that skips some of its sub-devices names the ready ones. One
    // with no ready sub-device keeps the duration label: there is no
    // sub-device count worth naming.
    const {readySubDeviceCount: readySubs, subDevices} = this.deviceList()[0];
    if (readySubs > 0 && readySubs < subDevices.length) {
      return `Start session on ${readySubs} sub-device${readySubs === 1 ? '' : 's'}`;
    }

    return `Start ${formatDurationCompact(this.durationMinutes())} session`;
  });

  constructor() {
    const flash = this.form.controls['flash'];
    flash.disable();
    this.form.controls['enableFlash'].valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((enabled) => {
        if (!enabled) {
          flash.disable();
          return;
        }
        this.subDevicesExpanded.set(false);
        this.selectDefaultFlashSubDevice();
        // Errors show again only after the user interacts with a field.
        flash.markAsUntouched();
        flash.enable();
      });

    // The dialog is opened with `disableClose`, so that a click outside does
    // not discard the form. Escape closes it, like Cancel. An open select
    // panel is above the dialog and takes the key first.
    this.dialogRef
      .keydownEvents()
      .pipe(
        filter(
          (event) =>
            event.key === 'Escape' &&
            !event.altKey &&
            !event.ctrlKey &&
            !event.metaKey &&
            !event.shiftKey,
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((event) => {
        event.preventDefault();
        this.dialogRef.close();
      });

    // Run the minute tick outside Angular's zone so zone-based builds (such as
    // the OSS Karma suite) do not treat the pending timer as unstable or run
    // global change detection on every tick.
    const now = new Date();
    const delay = (60 - now.getSeconds()) * 1000 - now.getMilliseconds();
    let timerId: ReturnType<typeof setTimeout> | undefined;
    let intervalId: ReturnType<typeof setInterval> | undefined;
    this.ngZone.runOutsideAngular(() => {
      timerId = setTimeout(() => {
        this.currentTime.set(Date.now());
        intervalId = setInterval(() => {
          this.currentTime.set(Date.now());
        }, 60000);
      }, delay);
    });
    this.destroyRef.onDestroy(() => {
      if (timerId != null) {
        clearTimeout(timerId);
      }
      if (intervalId != null) {
        clearInterval(intervalId);
      }
    });
  }

  /** Returns the selected Run as value for a device row ('' for Default). */
  runAsFor(deviceId: string): string {
    return this.runAsByDevice()[deviceId];
  }

  /** Sets the Run as value for one device row. */
  setDeviceRunAs(deviceId: string, runAs: string): void {
    this.runAsByDevice.update((current) => ({...current, [deviceId]: runAs}));
  }

  /**
   * Sets Run as on every ready device that accepts the identity. Default is
   * accepted by all devices.
   */
  applyRunAsToAll(runAs: string): void {
    const next: Record<string, string> = {...this.runAsByDevice()};
    for (const item of this.deviceList()) {
      if (
        item.isEligible &&
        (!runAs || item.runAsOptions.some((o) => o.name === runAs))
      ) {
        next[item.summary.id] = runAs;
      }
    }
    this.runAsByDevice.set(next);
  }

  /**
   * Switches the host multi-device dialog between follow and per-device Run
   * as. Its button is shown only while Run all as has identities to offer.
   */
  protected toggleRunAsMode(): void {
    if (!this.runAsPerDevice()) {
      this.runAsPerDevice.set(true);
      return;
    }
    const mixed = this.hasMixedRunAs();
    this.runAsPerDevice.set(false);
    if (mixed) {
      // Rows that differ go back to the identity the dialog opened with.
      this.applyRunAsToAll(this.globalRunAsOptions[0].name);
    }
  }

  /** Expands or collapses the sub-device list for a single testbed. */
  toggleSubDevices(): void {
    this.subDevicesExpanded.update((expanded) => !expanded);
  }

  /** Toggles the Advanced settings disclosure section. */
  toggleAdvancedSettings(): void {
    const willOpen = !this.showAdvancedSettings();
    this.showAdvancedSettings.set(willOpen);
    if (willOpen) {
      this.subDevicesExpanded.set(false);
    }
  }

  /** Resets proxy, stream quality, and video cap controls to their defaults. */
  resetAdvancedSettings(): void {
    this.form.controls['proxyType'].setValue(
      DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
    );
    this.form.controls['videoResolution'].setValue('DEFAULT');
    this.form.controls['limitVideoSize'].setValue(false);
  }

  /** Sets the video resolution segmented control value. */
  setVideoResolution(resolution: VideoResolution): void {
    this.form.controls['videoResolution'].setValue(resolution);
  }

  /**
   * Removes a skipped device from the dialog list. Only skipped rows have a
   * remove button, so the session options from the backend stay valid.
   */
  protected removeDevice(index: number): void {
    const updatedList = this.deviceList().filter((_, idx) => idx !== index);
    this.deviceList.set(updatedList);

    if (updatedList.length === 0) {
      this.dialogRef.close();
    }
  }

  /** Updates the session duration in minutes, clamped to the valid range. */
  updateDuration(minutes: number): void {
    const clamped = Math.min(
      this.maxDurationMinutes,
      Math.max(
        MIN_DURATION_MINUTES,
        Math.round(minutes || MIN_DURATION_MINUTES),
      ),
    );
    this.form.controls['durationMinutes'].setValue(clamped);
    this.durationHoursControl.setValue(Math.floor(clamped / 60));
    this.durationMinutesControl.setValue(clamped % 60);
  }

  /**
   * Sets the duration from the `[hr | min]` boxes when the user commits one of
   * them with Tab, Enter or by leaving it. The two parts are added up, so
   * 3 hr 70 min becomes 4 hr 10 min, and the total is clamped to the allowed
   * range. An empty box counts as 0 and decimals are dropped. Nothing changes
   * while the user is still typing.
   */
  protected onDurationPartsChange(): void {
    this.updateDuration(
      Math.trunc(this.durationHoursControl.value ?? 0) * 60 +
        Math.trunc(this.durationMinutesControl.value ?? 0),
    );
  }

  /** Validates the form and closes with the launch request. */
  startSession(): void {
    if (!this.canStartSession()) {
      return;
    }
    this.startingSession.set(true);

    const value = this.form.getRawValue();
    const readyConfigs: DeviceRemoteControlConfig[] = this.readyDevices().map(
      (item) => ({
        deviceId: item.requestDeviceId,
        runAs: this.runAsFor(item.summary.id),
        // The row of a sub-device target is listed under the sub-device's ID.
        subDeviceId: this.data.isSubDevice ? item.summary.id : '',
      }),
    );

    const videoResolution = value['videoResolution'];
    const flash = value['flash'];

    const req: RemoteControlDevicesRequest = {
      deviceConfigs: readyConfigs,
      durationSeconds: value['durationMinutes'] * 60,
      proxyType: value['proxyType'],
      videoResolution:
        videoResolution === 'DEFAULT' ? undefined : videoResolution,
      maxVideoSize: value['limitVideoSize'] ? '1024' : 'DEFAULT',
      flashOptions: value['enableFlash']
        ? {
            branch: flash['branch'].trim(),
            buildId: flash['buildId'].trim(),
            target: flash['target'].trim(),
            subDeviceId: flash['subDeviceId'],
          }
        : undefined,
    };

    this.dialogRef.close(req);
  }

  /** Builds the device rows from the dialog data: ready ones first. */
  private buildDeviceList(): DeviceListItem[] {
    const results = this.data.eligibilityResults;

    const {isSubDevice} = this.data;

    const items: DeviceListItem[] = this.data.devices.map((device) => {
      // A sub-device is the only target of its dialog. Its result carries the
      // ID of the sub-device, and its row shows the sub-device, not the
      // testbed.
      const result = isSubDevice
        ? results[0]
        : results.find((r) => r.deviceId === device.id);
      let summary = device;
      if (isSubDevice) {
        const matchingSub = device.subDevices?.find(
          (sd) => sd.id === result?.deviceId,
        );
        summary = {
          id: matchingSub?.id ?? '',
          model: matchingSub?.model ?? '',
          isTestbed: true,
          subDevices: [],
        };
      }

      const runAsOptions = result?.runAsOptions ?? [];
      const isEligible = result?.isEligible ?? false;
      const skipReason = isEligible
        ? ''
        : (result?.ineligibilityReason?.message ?? 'Ineligible');

      const rawSubDevices: SubDeviceEligibilityResult[] =
        result?.subDeviceResults ?? [];
      const eligibleSubDevices = rawSubDevices.filter((s) => s.isEligible);
      const subDevices = [
        ...eligibleSubDevices,
        ...rawSubDevices.filter((s) => !s.isEligible),
      ];
      const readySubDeviceCount = eligibleSubDevices.length;

      return {
        summary,
        requestDeviceId: device.id,
        isEligible,
        skipReason,
        runAsOptions,
        runAsTooltipByName: buildRunAsTooltipMap(runAsOptions),
        subDevices,
        readySubDeviceCount,
        subDeviceSkippedWarning: formatSubDeviceSkippedWarning(
          subDevices.length,
          readySubDeviceCount,
        ),
      };
    });

    // Show ready devices first and skipped devices after so rows align cleanly.
    return [
      ...items.filter((item) => item.isEligible),
      ...items.filter((item) => !item.isEligible),
    ];
  }

  /**
   * Builds the initial per-device Run as map. A ready device opens on the
   * first identity that every ready device accepts, or on Default when they
   * share none. With one ready device, that is its own first identity. A
   * skipped device has Default.
   */
  private buildInitialRunAsMap(): Record<string, string> {
    const initialRunAs = this.globalRunAsOptions[0]?.name ?? '';
    const map: Record<string, string> = {};
    for (const item of this.deviceList()) {
      map[item.summary.id] = item.isEligible ? initialRunAs : '';
    }
    return map;
  }

  /** Selects the first ready sub-device to flash unless one is selected. */
  private selectDefaultFlashSubDevice(): void {
    const eligibleSubs = this.eligibleSubDevices();
    const subDeviceId = this.form.controls['flash'].controls['subDeviceId'];
    if (!eligibleSubs.some((s) => s.deviceId === subDeviceId.value)) {
      subDeviceId.setValue(eligibleSubs[0]?.deviceId ?? '');
    }
  }
}

function buildRunAsTooltipMap(
  options: readonly RunAsCandidate[],
): Readonly<Record<string, string>> {
  const tooltips: Record<string, string> = {'': 'Default'};
  for (const option of options) {
    tooltips[option.name] = option.tooltip;
  }
  return tooltips;
}

function formatSubDeviceSkippedWarning(total: number, ready: number): string {
  const skipped = total - ready;
  if (total === 0 || skipped === 0) {
    return '';
  }
  if (ready === 0) {
    return `${skipped} of ${total} sub-devices will be skipped.`;
  }
  const readyPhrase =
    ready === 1
      ? 'The session uses the ready one.'
      : `The session uses the ${ready} ready ones.`;
  return `${skipped} of ${total} sub-devices will be skipped. ${readyPhrase}`;
}

/** Requires a value that is not empty after trimming. */
function requiredTrimmed(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  return typeof value === 'string' && value.trim() ? null : {'required': true};
}

function formatDurationCompact(minutes: number): string {
  const hours = Math.floor(minutes / 60);
  const rem = minutes % 60;
  if (hours > 0 && rem > 0) {
    return `${hours}h ${rem}m`;
  }
  if (hours > 0) {
    return `${hours}h`;
  }
  return `${rem}m`;
}

/** Labels a preset in minutes below one hour and in hours from there on. */
function formatChipDuration(minutes: number): string {
  return minutes < 60 ? `${minutes}m` : `${minutes / 60}h`;
}

function joinWithAnd(items: readonly string[]): string {
  if (items.length <= 2) {
    return items.join(' and ');
  }
  return `${items.slice(0, -1).join(', ')}, and ${items[items.length - 1]}`;
}
