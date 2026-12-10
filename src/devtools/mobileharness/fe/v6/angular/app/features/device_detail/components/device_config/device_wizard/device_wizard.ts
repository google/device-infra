import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
  TemplateRef,
  viewChild,
} from '@angular/core';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {finalize} from 'rxjs/operators';

import {DEFAULT_DEVICE_CONFIG} from '../../../../../core/constants/device_config_constants';
import {
  ConfigSection,
  type DeviceConfig,
  UpdateDeviceConfigRequest,
} from '../../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {Environment} from '../../../../../core/services/environment';
import {normalizeDeviceConfig} from '../../../../../core/utils/device_config_utils';
import {ActionErrorContent} from '../../../../../shared/components/action_error_content/action_error_content';
import {Footer} from '../../../../../shared/components/config_common/footer/footer';
import {
  ReviewTable,
  type ReviewTableRow,
} from '../../../../../shared/components/config_common/review_table/review_table';
import {
  WizardStep,
  WizardStepper,
} from '../../../../../shared/components/config_common/wizard_stepper/wizard_stepper';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useConfigDialogActions} from '../../../../../shared/composables/config_dialog_actions';
import {
  formatErrorDetails,
  getErrorMessage,
} from '../../../../../shared/utils/error_utils';
import {Dimensions} from '../steps/dimensions/dimensions';
import {Permissions} from '../steps/permissions/permissions';
import {Wifi} from '../steps/wifi/wifi';

/** Data passed to the {@link DeviceWizard} dialog. */
export interface DeviceWizardDialogData {
  source: string;
  deviceId: string;
  config?: DeviceConfig | null;
  hostName?: string;
  universe?: string;
  onSuccess?: () => void;
}

/**
 * Component for displaying the device configuration wizard dialog.
 *
 * It is used to configure the device's dimensions, owners, and other
 * properties.
 */
@Component({
  selector: 'app-device-wizard',
  templateUrl: './device_wizard.ng.html',
  styleUrl: './device_wizard.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatDialogModule,
    MatProgressSpinnerModule,
    WizardStepper,
    Dialog,
    Footer,
    Permissions,
    Wifi,
    Dimensions,
    ReviewTable,
  ],
})
export class DeviceWizard {
  readonly data = inject<DeviceWizardDialogData>(MAT_DIALOG_DATA);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly dialog = inject(MatDialog);
  private readonly dialogRef = inject(MatDialogRef<DeviceWizard>);
  private readonly environment = inject(Environment);

  private readonly dialogActions = useConfigDialogActions({
    dialogRef: this.dialogRef,
    onCancelSelfLockout: () => {
      // If user cancels self-lockout, take them back to the permissions step.
      this.currentStep.set('permissions');
    },
    onSubmitOverride: () => {
      // If user proceeds anyway, force-save with selfLockout override enabled.
      this.submit(true, true);
    },
  });
  readonly isGoogleInternal = this.environment.isGoogleInternal();

  // used for wizard stepper
  readonly permissionsTemplate = viewChild<TemplateRef<{}>>('permissions');
  readonly wifiTemplate = viewChild<TemplateRef<{}>>('wifi');
  readonly dimensionsTemplate = viewChild<TemplateRef<{}>>('dimensions');
  readonly reviewTemplate = viewChild<TemplateRef<{}>>('review');

  readonly WIZARD_STEPS_NEW = computed<WizardStep[]>(() => {
    const permissions = this.permissionsTemplate();
    const wifi = this.wifiTemplate();
    const dimensions = this.dimensionsTemplate();
    const review = this.reviewTemplate();

    if (!permissions || !wifi || !dimensions || !review) {
      return [];
    }

    return [
      {
        id: 'permissions',
        label: 'Permissions',
        template: permissions,
      },
      {id: 'wifi', label: 'Wi-Fi', template: wifi},
      {
        id: 'dimensions',
        label: 'Dimensions',
        template: dimensions,
      },
      {
        id: 'review-and-submit',
        label: 'Review & Submit',
        template: review,
      },
    ];
  });

  currentStep = signal<string>('permissions');

  config: DeviceConfig = structuredClone(DEFAULT_DEVICE_CONFIG);

  // used for dimensions step duplicate check
  hasError = false;
  errorStep = 'dimensions';

  // used for review & submit step
  dataSource: ReviewTableRow[] = [];

  // used for apply changes button
  readonly stepper = viewChild<WizardStepper>('stepper');
  verifying = signal<boolean>(false);
  applyChangesDisabled = signal<boolean>(true);

  constructor() {
    // A copied configuration goes straight to review, so it is loaded and its
    // review table is built here. A new configuration builds the table when
    // the review step is reached.
    if (this.data.source === 'copy') {
      this.config = normalizeDeviceConfig(this.data.config ?? null);
      this.covertToReviewTable();
    }
  }

  onCurrentStepChange(currentStep: string) {
    this.currentStep.set(currentStep);
    if (currentStep === 'review-and-submit') {
      this.covertToReviewTable();
    }
  }

  covertToReviewTable() {
    const supportDimensions = (this.config.dimensions?.supported || []).filter(
      (item) => !(!item.name && !item.value),
    );
    const requiredDimensions = (this.config.dimensions?.required || []).filter(
      (item) => !(!item.name && !item.value),
    );
    const owners = this.config.permissions?.owners || [];
    const executors = this.config.permissions?.executors || [];

    this.dataSource = [];

    if (this.isGoogleInternal) {
      this.dataSource.push(
        {type: 'title', feature: 'Permissions'},
        {
          type: 'data',
          feature: 'Owners',
          value: owners.length > 0 ? owners.join(', ') : 'None',
        },
        {
          type: 'data',
          feature: 'Executors',
          value: executors.length > 0 ? executors.join(', ') : 'None',
        },
      );
    }

    this.dataSource.push(
      {type: 'title', feature: 'Wi-Fi'},
      {
        type: 'data',
        feature: 'Type',
        value:
          !this.config.wifi?.type || this.config.wifi.type === 'none'
            ? 'None'
            : this.config.wifi.type,
      },
      {
        type: 'data',
        feature: 'SSID',
        value: this.config.wifi?.ssid || 'None',
      },
      {
        type: 'data',
        feature: 'Hidden Network',
        value: this.config.wifi?.scanSsid ? 'Yes' : 'No',
      },
      {type: 'title', feature: 'Dimensions'},
      {
        type: 'data',
        feature: 'Supported Dimensions',
        value: supportDimensions,
        valueType: 'dimensions',
      },
      {
        type: 'data',
        feature: 'Required Dimensions',
        value: requiredDimensions,
        valueType: 'dimensions',
      },
    );

    if (this.isGoogleInternal && this.data.source === 'copy') {
      this.dataSource.push(
        {
          type: 'title',
          feature: 'Stability & Reboot',
        },
        {
          type: 'data',
          feature: 'Max Consecutive Failures',
          value: this.config.settings?.maxConsecutiveFail,
        },
        {
          type: 'data',
          feature: 'Max Tests between Reboots',
          value: this.config.settings?.maxConsecutiveTest,
        },
      );
    }
  }

  submit(overrideSelfLockout = false, bypassOwnerCheck = false) {
    const owners = this.config.permissions?.owners || [];
    if (!bypassOwnerCheck && owners.length === 0) {
      this.dialogActions.emptyOwnerWarning('device', () => {
        this.submit(
          /* overrideSelfLockout= */ true,
          /* bypassOwnerCheck= */ true,
        );
      });
      return;
    }

    if (this.data.source === 'copy') {
      this.verifying.set(true);
    } else {
      this.stepper()?.verifying.set(true);
    }

    const deviceConfig = {...this.config};
    if (deviceConfig.wifi && deviceConfig.wifi.type === 'none') {
      deviceConfig.wifi = undefined;
    }

    const request: UpdateDeviceConfigRequest = {
      id: this.data.deviceId,
      config: deviceConfig,
      section: ConfigSection.ALL,
      options: {overrideSelfLockout},
      universe: this.data.universe,
    };

    this.configService
      .updateDeviceConfig(request)
      .pipe(
        finalize(() => {
          if (this.data.source === 'copy') {
            this.verifying.set(false);
          } else {
            this.stepper()?.verifying.set(false);
          }
        }),
      )
      .subscribe({
        next: (result) => {
          if (!result.success) {
            this.dialogActions.error(result.error?.code);
            return;
          }

          this.data.onSuccess?.();
          this.dialogActions.success({showPermissionsHint: true});
        },
        error: (err) => {
          // Use ActionErrorContent to display detailed error messages (e.g., specific section with
          // invalid user IDs) to the user with structured layout.
          this.dialog.open(ActionErrorContent, {
            data: {
              errorMessage: getErrorMessage(err),
              errorDetails: formatErrorDetails(err),
              errorTitle: 'Failed to update Device Configuration',
            },
          });
        },
      });
  }
}
