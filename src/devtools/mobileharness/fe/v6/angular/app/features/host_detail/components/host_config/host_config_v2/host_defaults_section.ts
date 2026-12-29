/**
 * @fileoverview Default device config / Shared device config section for the 1P
 * single-host configuration dialog v2: a read-first overview table paired with
 * a kept-mounted inline edit form.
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
  model,
  output,
  viewChild,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';

import {
  ConfiguredDimension,
  DeviceWifi,
} from '../../../../../core/models/device_config_models';
import {
  ConfigDefaultConfigTableComponent,
  DefaultConfigDriftState,
  DefaultConfigItem,
} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfigFilterFieldComponent} from '../../../../../shared/components/config_common/filter_field/filter_field';
import {ConfigLimitFieldComponent} from '../../../../../shared/components/config_common/limit_field/limit_field';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {WifiFormComponent} from '../../../../../shared/components/config_common/wifi_form/wifi_form';
import {
  hasWifiEdits,
  WifiSuggestion,
} from '../../../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {
  hasSamePrincipalSet,
  SINGLE_CONFIG_DIMENSION_LABELS,
} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';
import {
  DerivedHostConfigView,
  getHostExecutorsSupport,
  HostDefaultsDirtyFlags,
  SavedHostConfigState,
} from './host_config_v2_utils';
import {computeCurrentDefaultItems} from './host_defaults_flow_utils';

const NO_OWNERS_TEXT =
  'None. Anyone at Google can change this host and its devices.';

const CLEAN_FLAGS: HostDefaultsDirtyFlags = {
  executors: false,
  wifi: false,
  dimensions: false,
  settings: false,
};

/** Overview table and inline editor for a host's default/shared device config. */
@Component({
  selector: 'app-host-defaults-section',
  templateUrl: './host_defaults_section.ng.html',
  styleUrl: './host_defaults_section.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigDefaultConfigTableComponent,
    ConfigFilterFieldComponent,
    ConfigLimitFieldComponent,
    ConfigPrincipalInputComponent,
    DimensionFormComponent,
    MatButtonModule,
    WifiFormComponent,
  ],
})
export class HostDefaultsSectionComponent {
  /** Derived host configuration state and saved baseline. */
  readonly view = input.required<DerivedHostConfigView>();
  /** Effective host admins (including unsaved edits in Host admins). */
  readonly admins = input.required<readonly string[]>();
  /** Counts-only drift comparison state for existing devices on the host. */
  readonly drift = input<DefaultConfigDriftState>({state: 'loading'});
  /** Ranked Wi-Fi autocomplete suggestions. */
  readonly wifiSuggestions = input<readonly WifiSuggestion[]>([]);
  /** Whether the inline edit form is shown instead of the overview table. */
  readonly editing = model(false);

  /** Emits when the user clicks a differing-devices count button. */
  readonly openItem = output<DefaultConfigItem>();
  /** Emits when the user clicks Try again after a failed drift comparison. */
  readonly retryDrift = output<void>();
  /** Emits when the user clicks Edit host admins inside the inline form. */
  readonly editAdmins = output<void>();

  private readonly injector = inject(Injector);
  private readonly introEl = viewChild<ElementRef<HTMLElement>>('introEl');
  private readonly table = viewChild(ConfigDefaultConfigTableComponent);
  private readonly executorsInput =
    viewChild<ConfigPrincipalInputComponent>('executorsInput');
  private readonly wifiForm = viewChild<WifiFormComponent>('wifiForm');
  private readonly dimFilterField = viewChild(ConfigFilterFieldComponent);
  private readonly dimForm = viewChild<DimensionFormComponent>('dimForm');
  private readonly failsField =
    viewChild<ConfigLimitFieldComponent>('failsField');
  private readonly testsField =
    viewChild<ConfigLimitFieldComponent>('testsField');
  private lastProblemKey = '';

  protected readonly dimensionLabels = SINGLE_CONFIG_DIMENSION_LABELS;

  /** Committed default executors. */
  readonly executors = linkedSignal<DerivedHostConfigView, readonly string[]>({
    source: this.view,
    computation: (v) => [...v.saved.executors],
  });
  /** Edited default Wi-Fi network. */
  readonly wifi = linkedSignal<DerivedHostConfigView, DeviceWifi>({
    source: this.view,
    computation: (v) => ({...v.saved.wifi}),
  });
  protected readonly wifiPasswordRequired = linkedSignal<
    DerivedHostConfigView,
    boolean
  >({
    source: this.view,
    computation: () => false,
  });
  protected readonly dimFilter = linkedSignal<DerivedHostConfigView, string>({
    source: this.view,
    computation: () => '',
  });
  /** Edited `max_consecutive_fail` (null while invalid/empty). */
  readonly maxConsecutiveFail = linkedSignal<
    DerivedHostConfigView,
    number | null
  >({
    source: this.view,
    computation: (v) => v.saved.maxConsecutiveFail,
  });
  /** Edited `max_consecutive_test` (null while invalid/empty). */
  readonly maxConsecutiveTest = linkedSignal<
    DerivedHostConfigView,
    number | null
  >({
    source: this.view,
    computation: (v) => v.saved.maxConsecutiveTest,
  });

  private readonly capturedIntroHeight = linkedSignal<
    DerivedHostConfigView,
    number | null
  >({
    source: this.view,
    computation: () => null,
  });

  protected readonly introMinHeight = computed(() =>
    this.drift().state === 'failed' ? this.capturedIntroHeight() : null,
  );

  protected readonly canEdit = computed(
    () => !this.view().readOnly && !this.view().lockAll,
  );

  private readonly effectiveExecutors = computed(
    () => this.executorsInput()?.effectiveValues() ?? this.executors(),
  );

  protected readonly executorsSupport = computed(() =>
    getHostExecutorsSupport(this.effectiveExecutors(), this.view().shared),
  );

  /** Current edited dimensions (including emptied kept rows). */
  readonly dimensionsDraft = computed<readonly ConfiguredDimension[]>(
    () => this.dimForm()?.draft() ?? this.view().saved.dimensions,
  );

  /** Per-subfield dirty flags used to construct minimal update masks. */
  readonly dirtySubfields = computed<HostDefaultsDirtyFlags>(() => {
    if (!this.canEdit()) return CLEAN_FLAGS;
    const saved = this.view().saved;
    return {
      executors: !hasSamePrincipalSet(
        this.effectiveExecutors(),
        saved.executors,
      ),
      wifi:
        hasWifiEdits(saved.wifi, this.wifi()) ||
        (this.wifiPasswordRequired() && !this.wifi().psk),
      dimensions: this.dimForm()?.isDirty() ?? false,
      settings:
        this.maxConsecutiveFail() !== saved.maxConsecutiveFail ||
        this.maxConsecutiveTest() !== saved.maxConsecutiveTest,
    };
  });

  /** Whether any editable subfield in this section has unsaved changes. */
  readonly isDirty = computed(() => {
    const flags = this.dirtySubfields();
    return flags.executors || flags.wifi || flags.dimensions || flags.settings;
  });

  /** Overview items reflecting current edits (including Host admins edits). */
  readonly items = computed<readonly DefaultConfigItem[]>(() => {
    const v = this.view();
    if (!this.canEdit()) return v.saved.defaultItems;
    return computeCurrentDefaultItems(
      v.saved.defaultItems,
      {
        owners: this.admins(),
        executors: this.effectiveExecutors(),
        wifi: {...this.wifi(), ssid: this.wifi().ssid.trim()},
        dimensions: this.dimensionsDraft(),
        maxConsecutiveFail: this.maxConsecutiveFail(),
        maxConsecutiveTest: this.maxConsecutiveTest(),
      },
      {wifiDirty: this.dirtySubfields().wifi},
    );
  });

  protected readonly ownersText = computed(() => {
    const owners = this.items()[0]?.values ?? [];
    return owners.length > 0 ? owners.join(', ') : NO_OWNERS_TEXT;
  });

  /** Total number of validation problems across the inline edit form. */
  readonly problemCount = computed(() => {
    if (!this.canEdit()) return 0;
    return (
      (this.executorsInput()?.problem() ? 1 : 0) +
      (this.wifiForm()?.problem() ? 1 : 0) +
      (this.dimForm()?.problemCount() ?? 0) +
      (this.failsField()?.hasProblem() ? 1 : 0) +
      (this.testsField()?.hasProblem() ? 1 : 0)
    );
  });

  /**
   * Captures the rendered intro height before swapping to the drift-failure
   * line, skipping when hidden (`offsetHeight === 0`) so the CSS minimum stays.
   */
  captureIntroHeight(): void {
    const height = this.introEl()?.nativeElement.offsetHeight ?? 0;
    if (height > 0) {
      this.capturedIntroHeight.set(height);
    }
  }

  /** Commits pending text in the executors and dimensions inputs. */
  commitPending(): void {
    this.executorsInput()?.commit();
    this.dimForm()?.commitPending();
  }

  /** Opens the inline form, clears any dimension filter, and focuses a problem. */
  focusNextProblem(): void {
    if (!this.canEdit()) return;
    this.editing.set(true);
    this.dimFilter.set('');
    this.dimFilterField()?.clear();
    afterNextRender(
      () => {
        const targets: Array<{key: string; focus: () => void}> = [];
        const execs = this.executorsInput();
        const wifi = this.wifiForm();
        const dims = this.dimForm();
        const fails = this.failsField();
        const tests = this.testsField();
        if (execs?.problem()) {
          targets.push({
            key: 'executors',
            focus: () => {
              execs.focus();
            },
          });
        }
        if (wifi?.problem()) {
          targets.push({
            key: 'wifi',
            focus: () => {
              wifi.focus();
            },
          });
        }
        if (dims && dims.problemCount() > 0) {
          targets.push({
            key: 'dimensions',
            focus: () => {
              dims.focusNextProblem();
            },
          });
        }
        if (fails?.hasProblem()) {
          targets.push({
            key: 'fails',
            focus: () => {
              fails.focus();
            },
          });
        }
        if (tests?.hasProblem()) {
          targets.push({
            key: 'tests',
            focus: () => {
              tests.focus();
            },
          });
        }
        if (targets.length === 0) return;
        const idx = targets.findIndex((t) => t.key === this.lastProblemKey);
        const next = targets[(idx + 1) % targets.length];
        this.lastProblemKey = next.key;
        next.focus();
      },
      {injector: this.injector},
    );
  }

  /** Restores all inline form fields to the saved baseline. */
  reset(): void {
    const saved = this.view().saved;
    this.executorsInput()?.setValues(saved.executors);
    this.wifiForm()?.useWifi(saved.wifi);
    this.dimForm()?.reset();
    this.failsField()?.set(saved.maxConsecutiveFail);
    this.testsField()?.set(saved.maxConsecutiveTest);
  }

  /** Fills the inline form from another host's saved state without saving. */
  fillFromCopy(from: SavedHostConfigState, includeWifi: boolean): void {
    this.executorsInput()?.setValues(from.executors);
    if (includeWifi) {
      this.wifiForm()?.useWifi(from.wifi);
    }
    this.dimForm()?.fill(from.dimensions);
    this.failsField()?.set(from.maxConsecutiveFail);
    this.testsField()?.set(from.maxConsecutiveTest);
  }

  /** Focuses the differing-devices button for `key`, if currently rendered. */
  focusItem(key: string): boolean {
    return this.table()?.focusItem(key) ?? false;
  }
}
