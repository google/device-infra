import {TestKey} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {ApplicationRef, getDebugNode} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {MatSelect} from '@angular/material/select';
import {MatSelectHarness} from '@angular/material/select/testing';
import {MatTooltip} from '@angular/material/tooltip';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {APP_DATA} from '../../../../core/models/app_data';
import {
  DeviceEligibilityResult,
  DeviceProxyType,
  RunAsCandidate,
  RunAsCandidateType,
  SessionOptions,
} from '../../../../core/models/host_overview';
import {RemoteControlDialogData} from '../remote_control.types';
import {RemoteControlDialog} from './remote_control_dialog';

/** The identity name and leading icon shown for a Run as menu row. */
interface RunAsMenuRow {
  name: string;
  icon: string;
}

type ResultListField = 'runAsOptions' | 'subDeviceResults';

/** An eligibility result whose list fields default to empty when omitted. */
type EligibilityResultFixture = Omit<DeviceEligibilityResult, ResultListField> &
  Partial<Pick<DeviceEligibilityResult, ResultListField>>;

/** Dialog data for a test, with eligibility results given as fixtures. */
type DialogDataFixture = Partial<
  Omit<RemoteControlDialogData, 'eligibilityResults' | 'sessionOptions'>
> & {
  eligibilityResults: EligibilityResultFixture[];
  sessionOptions: SessionOptions;
};

/** Returns the Run as candidate the backend describes for the caller. */
function user(name: string): RunAsCandidate {
  return {name, tooltip: name, type: RunAsCandidateType.USER};
}

/** Returns the Run as candidate the backend describes for a group. */
function group(name: string): RunAsCandidate {
  return {
    name,
    tooltip: `${name} (MDB group)`,
    type: RunAsCandidateType.GROUP,
  };
}

/** Returns a Run as candidate of unspecified type whose tooltip is its name. */
function candidate(name: string): RunAsCandidate {
  return {
    name,
    tooltip: name,
    type: RunAsCandidateType.TYPE_UNSPECIFIED,
  };
}

describe('RemoteControlDialog', () => {
  let fixture: ComponentFixture<MatTestDialogOpener<RemoteControlDialog>>;
  let component: RemoteControlDialog;
  let dialogRef: MatDialogRef<RemoteControlDialog>;
  let appRef: ApplicationRef;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [RemoteControlDialog, MatTestDialogOpenerModule],
      providers: [provideNoopAnimations()],
    }).compileComponents();
  });

  function closeAndDestroy() {
    if (dialogRef) {
      (dialogRef.close as jasmine.Spy).and.callThrough();
      dialogRef.close();
      tickAndDetectChanges();
      dialogRef = undefined!;
    }
    fixture?.destroy();
    fixture = undefined!;
  }

  afterEach(() => {
    closeAndDestroy();
    TestBed.inject(MatDialog).closeAll();
  });

  function tickAndDetectChanges() {
    fixture.detectChanges();
    appRef.tick();
  }

  function initComponent(data: DialogDataFixture) {
    closeAndDestroy();
    const dialogData: RemoteControlDialogData = {
      devices: [],
      isSubDevice: false,
      hostName: 'host-a.example.com',
      ...data,
      eligibilityResults: data.eligibilityResults.map((result) => ({
        runAsOptions: [],
        subDeviceResults: [],
        ...result,
      })),
    };
    // The dialog is opened as RemoteControlService opens it.
    fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent(RemoteControlDialog, {
        data: dialogData,
        disableClose: true,
      }),
    );
    appRef = TestBed.inject(ApplicationRef);
    tickAndDetectChanges();
    component = fixture.componentInstance.dialogRef.componentInstance;
    dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
  }

  function queryDialogRoot(): HTMLElement {
    const dialogs = document.querySelectorAll('app-remote-control-dialog');
    return dialogs[dialogs.length - 1] as HTMLElement;
  }

  /** Returns the hours or the minutes box of the duration. */
  function queryDurationBox(part: 'h' | 'm'): HTMLInputElement {
    return queryDialogRoot().querySelector<HTMLInputElement>(
      `#rc-duration-${part}`,
    )!;
  }

  /** Types `text` into a duration box without committing it. */
  function typeDuration(part: 'h' | 'm', text: string): void {
    const box = queryDurationBox(part);
    box.value = text;
    box.dispatchEvent(new Event('input'));
  }

  /** Types into both duration boxes and commits them, as Tab does. */
  function enterDuration(hours: string, minutes: string): void {
    typeDuration('h', hours);
    typeDuration('m', minutes);
    queryDurationBox('m').dispatchEvent(new Event('change'));
  }

  /** Returns the Material select with the given element ID. */
  function querySelect(id: string): MatSelect {
    const element = queryDialogRoot().querySelector(`#${id}`)!;
    return getDebugNode(element)!.injector.get(MatSelect);
  }

  /** Returns the tooltip message of the element with the given ID. */
  function queryTooltip(id: string): string {
    const element = queryDialogRoot().querySelector(`#${id}`)!;
    return getDebugNode(element)!.injector.get(MatTooltip).message;
  }

  /** Loads the harness for the select with the given element ID. */
  function loadSelectHarness(id: string): Promise<MatSelectHarness> {
    return TestbedHarnessEnvironment.documentRootLoader(fixture).getHarness(
      MatSelectHarness.with({selector: `#${id}`}),
    );
  }

  /**
   * Waits for Material selects to apply their initial form values, which they
   * defer by a microtask, and renders the result.
   */
  async function applyInitialSelectValues(): Promise<void> {
    await fixture.whenStable();
    tickAndDetectChanges();
  }

  /** Closes an open select with Escape, leaving the dialog open. */
  async function closeSelect(select: MatSelectHarness): Promise<void> {
    await (await select.host()).sendKeys(TestKey.ESCAPE);
  }

  it('creates the dialog', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(fixture).toBeTruthy();
  });

  it('syncs hour and minute inputs to total duration minutes', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    enterDuration('1', '30');
    tickAndDetectChanges();

    expect(component.form.get('durationMinutes')?.value).toBe(90);
    expect(queryDurationBox('h').value).toBe('1');
    expect(queryDurationBox('m').value).toBe('30');
    expect(component.primaryButtonLabel()).toBe('Start 1h 30m session');
  });

  it('updates the total duration when only the hours field changes', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [],
      },
      isSubDevice: false,
    });

    enterDuration('2', '0');
    tickAndDetectChanges();

    expect(component.form.controls['durationMinutes'].value).toBe(120);
    expect(component.primaryButtonLabel()).toBe('Start 2h session');
  });

  it('starts Run as at Default for a ready device without candidates', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [],
      },
      isSubDevice: false,
    });

    expect(component.runAsFor('device-1')).toBe('');
  });

  it('starts Run as at Default for a skipped device that has candidates', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [],
        },
        {
          deviceId: 'device-2',
          isEligible: false,
          runAsOptions: [candidate('group-b')],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [],
      },
      isSubDevice: false,
    });

    expect(component.runAsFor('device-1')).toBe('user1');
    expect(component.runAsFor('device-2')).toBe('');
  });

  it('keeps a typed duration within the maximum and shows the shared pool note when maxDurationHours is 3', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [],
      },
      isSubDevice: false,
    });

    enterDuration('3', '10');
    tickAndDetectChanges();

    expect(component.form.controls['durationMinutes'].value).toBe(180);
    expect(queryDialogRoot().textContent).toContain(
      'Maximum session duration is 3 hours because a shared pool device is included.',
    );
  });

  describe('duration typed into the hr and min boxes', () => {
    /** Opens a single device whose sessions may last 12 hours. */
    function openDevice(): void {
      initComponent({
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      });
    }

    /** Returns the duration after the boxes are committed with these texts. */
    function durationFor(hours: string, minutes: string): number {
      openDevice();
      enterDuration(hours, minutes);
      return component.form.controls['durationMinutes'].value;
    }

    it('carries minutes above 59 into the hours', () => {
      expect(durationFor('3', '70')).toBe(250);
    });

    it('lowers a total above the maximum to the maximum', () => {
      expect(durationFor('11', '70')).toBe(720);
    });

    it('raises a total below the minimum to 10 minutes', () => {
      expect(durationFor('0', '5')).toBe(10);
    });

    it('counts an empty box as 0', () => {
      expect(durationFor('3', '')).toBe(180);
    });

    it('counts text that is not a number as 0', () => {
      expect(durationFor('3', 'abc')).toBe(180);
    });

    it('drops decimals', () => {
      expect(durationFor('1.5', '30.5')).toBe(90);
    });

    it('reads a number written with an exponent', () => {
      expect(durationFor('3', '1e1')).toBe(190);
    });

    it('subtracts negative minutes from the hours', () => {
      expect(durationFor('3', '-5')).toBe(175);
    });

    it('names the converted duration on the primary button', () => {
      openDevice();

      enterDuration('3', '70');
      tickAndDetectChanges();

      expect(component.primaryButtonLabel()).toBe('Start 4h 10m session');
    });

    it('rewrites both boxes when one of them is committed', () => {
      openDevice();

      typeDuration('m', '70');
      queryDurationBox('m').dispatchEvent(new Event('change'));
      tickAndDetectChanges();

      expect([
        queryDurationBox('h').value,
        queryDurationBox('m').value,
      ]).toEqual(['4', '10']);
    });

    it('leaves the duration alone while the user is typing', () => {
      openDevice();

      typeDuration('m', '70');
      tickAndDetectChanges();

      expect(component.form.controls['durationMinutes'].value).toBe(180);
      expect(queryDurationBox('m').value).toBe('70');
    });
  });

  it('rewrites the boxes when a typed total above the maximum changes nothing', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [],
        commonProxyTypes: [],
      },
      isSubDevice: false,
    });
    const durationMinutes = component.form.controls['durationMinutes'];

    // 3 hr 70 min is above the maximum, so the duration stays at 3 hours.
    typeDuration('m', '70');
    queryDurationBox('m').dispatchEvent(new Event('change'));
    tickAndDetectChanges();

    expect(durationMinutes.value).toBe(180);
    expect(queryDurationBox('m').value).toBe('0');
  });

  it('maps eligible and skipped devices and orders ready devices before skipped ones', () => {
    initComponent({
      devices: [
        {id: 'device-busy', model: 'Pixel 7', isTestbed: false, subDevices: []},
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-busy',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Status is not IDLE.',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1'), candidate('user2')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: false,
          ineligibilityReason: {
            code: 'ACID_NOT_SUPPORTED',
            message: 'No AcidRemoteDriver',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1'), candidate('user2')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
      hostName: 'host-a.example.com',
    });

    expect(component.deviceList().map((d) => d.summary.id)).toEqual([
      'device-1',
      'device-busy',
      'device-2',
    ]);
    expect(component.deviceList()[0].isEligible).toBeTrue();
    expect(component.deviceList()[0].runAsOptions.map((o) => o.name)).toEqual([
      'user1',
      'user2',
    ]);
    expect(component.deviceList()[1].isEligible).toBeFalse();
    expect(component.deviceList()[1].skipReason).toBe('Status is not IDLE.');
    expect(component.deviceList()[2].isEligible).toBeFalse();
    expect(component.deviceList()[2].skipReason).toBe('No AcidRemoteDriver');
    expect(component.commonProxyModes).toEqual([DeviceProxyType.ADB_ONLY]);
    expect(component.globalRunAsOptions.map((o) => o.name)).toEqual([
      'user1',
      'user2',
    ]);
    expect(component.skippedDevicesWarningMessage()).toBe(
      '2 of 3 devices will be skipped. The session starts on the ready one.',
    );
    expect(component.primaryButtonLabel()).toBe('Start 1 session');
  });

  it('syncs globalRunAs to ready devices and ignores skipped devices', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1'), candidate('user2')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user1'), candidate('user3')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-3',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Not IDLE',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(querySelect('rc-global-run-as').value).toBe('user1');
    expect(component.runAsFor('device-1')).toBe('user1');
    expect(component.runAsFor('device-2')).toBe('user1');

    component.setDeviceRunAs('device-2', 'user3');
    tickAndDetectChanges();
    // Run all as is replaced by a status note while the rows differ.
    expect(queryDialogRoot().querySelector('#rc-global-run-as')).toBeNull();
    expect(component.runAsBarStatusText()).toBe(
      'Using different identities per device',
    );

    component.setDeviceRunAs('device-1', '');
    component.setDeviceRunAs('device-2', '');
    tickAndDetectChanges();
    // The rows agree again, and the dialog stays in per-device mode.
    expect(queryDialogRoot().querySelector('#rc-global-run-as')).toBeNull();
    expect(component.runAsBarStatusText()).toBe('Setting Run as per device');

    component.applyRunAsToAll('user1');
    tickAndDetectChanges();
    expect(component.runAsFor('device-1')).toBe('user1');
    expect(component.runAsFor('device-2')).toBe('user1');

    component.applyRunAsToAll('');
    tickAndDetectChanges();
    expect(component.runAsFor('device-1')).toBe('');
    expect(component.runAsFor('device-2')).toBe('');
  });

  it('defaults multi-device runAs to Default when no common groups exist', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user2')],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(queryDialogRoot().querySelector('#rc-global-run-as')).toBeNull();
    expect(component.runAsFor('device-1')).toBe('');
    expect(component.runAsFor('device-2')).toBe('');
  });

  it('closes directly with request on startSession without opening a second dialog', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-3',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Device is busy',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
      hostName: 'host-rc.example.com',
    });

    component.form.get('durationMinutes')?.setValue(60);
    component.form.get('proxyType')?.setValue(DeviceProxyType.ADB_ONLY);
    tickAndDetectChanges();

    expect(component.primaryButtonLabel()).toBe('Start 2 sessions');
    expect(component.skippedDevicesWarningMessage()).toBe(
      '1 of 3 devices will be skipped. Sessions start on the 2 ready ones.',
    );

    component.startSession();

    expect(dialogRef.close).toHaveBeenCalledOnceWith({
      deviceConfigs: [
        {deviceId: 'device-1', runAs: 'user1', subDeviceId: ''},
        {deviceId: 'device-2', runAs: 'user1', subDeviceId: ''},
      ],
      durationSeconds: 3600,
      proxyType: DeviceProxyType.ADB_ONLY,
      videoResolution: undefined,
      maxVideoSize: 'DEFAULT',
      flashOptions: undefined,
    });
  });

  it('shows neutral supporting text until empty build fields are touched and shows inline flash warning', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(component.flashWarningMessage()).toBe('');

    component.form.get('enableFlash')?.setValue(true);
    tickAndDetectChanges();

    expect(component.canStartSession()).toBeFalse();
    expect(component.primaryButtonLabel()).toBe('Flash and start session');
    expect(component.missingBuildFieldsMessage()).toBe(
      'Enter a branch, build ID, and target to flash.',
    );
    expect(component.hasTouchedMissingBuildField()).toBeFalse();
    expect(component.invalidFlashFields().has('branch')).toBeFalse();
    expect(component.flashWarningMessage()).toBe(
      'Flashing replaces the current build on device-1 before the session starts.',
    );

    component.form.get('flash.branch')?.markAsTouched();
    tickAndDetectChanges();

    expect(component.invalidFlashFields().has('branch')).toBeTrue();
    expect(component.hasTouchedMissingBuildField()).toBeTrue();

    component.form.get('flash.branch')?.setValue('git_main');
    component.form.get('flash.buildId')?.setValue('12345678');
    component.form.get('flash.target')?.setValue('husky-userdebug');
    tickAndDetectChanges();

    expect(component.hasTouchedMissingBuildField()).toBeFalse();
    expect(component.missingBuildFieldsMessage()).toBe('');
    expect(component.canStartSession()).toBeTrue();
  });

  it('marks empty build fields in the page once the field loses focus', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    const root = queryDialogRoot();
    // Simulate a real toggle click so the root form is already touched before
    // any build field loses focus.
    const flashToggle =
      root.querySelector<HTMLInputElement>('#rc-flash-toggle')!;
    flashToggle.click();
    flashToggle.dispatchEvent(new Event('blur'));
    tickAndDetectChanges();
    const branch = root.querySelector<HTMLInputElement>('#rc-build-branch')!;
    const buildId = root.querySelector<HTMLInputElement>('#rc-build-id')!;
    const buildSupport = () =>
      Array.from(root.querySelectorAll('.gm3-field-support')).find((el) =>
        el.textContent?.includes('to flash.'),
      );
    expect(branch.classList).not.toContain('is-invalid');
    expect(buildId.classList).not.toContain('is-invalid');
    expect(buildSupport()?.classList).not.toContain('is-error');

    branch.dispatchEvent(new Event('blur'));
    tickAndDetectChanges();

    expect(branch.classList).toContain('is-invalid');
    expect(buildId.classList).not.toContain('is-invalid');
    expect(buildSupport()?.classList).toContain('is-error');

    buildId.dispatchEvent(new Event('blur'));
    tickAndDetectChanges();

    expect(buildId.classList).toContain('is-invalid');
  });

  it('words the skipped sub-device warning for a single ready sub-device', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 8', types: []},
            {id: 'sub-2', model: 'Pixel 7', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {
              deviceId: 'sub-2',
              isEligible: false,
              ineligibilityReason: {
                code: 'DEVICE_NOT_IDLE',
                message: 'Device is busy',
              },
            },
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(component.primaryButtonLabel()).toBe(
      'Start session on 1 sub-device',
    );
    expect(queryDialogRoot().textContent).toContain(
      '1 of 2 sub-devices will be skipped. The session uses the ready one.',
    );
  });

  it('shows skipped sub-device warning even when collapsed and handles testbed flash target selection', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 8', types: []},
            {id: 'sub-2', model: 'Pixel 7', types: []},
            {id: 'sub-3', model: 'Pixel 6', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {
              deviceId: 'sub-2',
              isEligible: false,
              ineligibilityReason: {
                code: 'DEVICE_NOT_IDLE',
                message: 'Device is busy',
              },
            },
            {deviceId: 'sub-3', isEligible: true},
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(component.subDevicesExpanded()).toBeTrue();
    expect(component.primaryButtonLabel()).toBe(
      'Start session on 2 sub-devices',
    );
    expect(queryDialogRoot().textContent).toContain(
      '1 of 3 sub-devices will be skipped. The session uses the 2 ready ones.',
    );

    queryDialogRoot()
      .querySelector<HTMLButtonElement>('.sub-device-toggle')!
      .click();
    tickAndDetectChanges();
    expect(component.subDevicesExpanded()).toBeFalse();
    expect(queryDialogRoot().textContent).toContain(
      '1 of 3 sub-devices will be skipped. The session uses the 2 ready ones.',
    );

    component.form.get('enableFlash')?.setValue(true);
    component.form.get('flash.branch')?.setValue('git_master');
    component.form.get('flash.buildId')?.setValue('12345');
    component.form.get('flash.target')?.setValue('target');
    tickAndDetectChanges();

    expect(component.form.get('flash.subDeviceId')?.value).toBe('sub-1');
    expect(component.flashWarningMessage()).toBe(
      'Flashing replaces the current build on sub-1 before the session starts.',
    );
    expect(component.canStartSession()).toBeTrue();

    // The ready sub-devices are offered as single-choice chips; the skipped one is not.
    const subDeviceChips = Array.from(
      queryDialogRoot().querySelectorAll<HTMLElement>(
        '#rc-flash-subdevice .flash-subdevice-chip',
      ),
    );
    expect(
      subDeviceChips.map((chip) =>
        chip.querySelector('.flash-subdevice-id')?.textContent?.trim(),
      ),
    ).toEqual(['sub-1', 'sub-3']);
    const subDeviceRadios = subDeviceChips.map(
      (chip) => chip.querySelector<HTMLInputElement>('input[type="radio"]')!,
    );
    expect(subDeviceRadios.map((radio) => radio.checked)).toEqual([
      true,
      false,
    ]);

    // Choosing another sub-device chip closes with it in flashOptions.
    subDeviceRadios[1].click();
    tickAndDetectChanges();
    expect(subDeviceRadios.map((radio) => radio.checked)).toEqual([
      false,
      true,
    ]);
    component.startSession();

    expect(dialogRef.close).toHaveBeenCalledOnceWith(
      jasmine.objectContaining({
        flashOptions: {
          branch: 'git_master',
          buildId: '12345',
          target: 'target',
          subDeviceId: 'sub-3',
        },
      }),
    );
  });

  describe('Sub-device to flash chips', () => {
    /**
     * Opens a testbed with two ready sub-devices, switches Flash build on and
     * returns the chips.
     */
    function openFlashChips(): HTMLElement[] {
      initComponent({
        devices: [
          {
            id: 'testbed-1',
            model: 'Testbed',
            isTestbed: true,
            subDevices: [
              {id: 'sub-1', model: 'Pixel 8', types: []},
              {id: 'sub-2', model: 'Pixel 7', types: []},
            ],
          },
        ],
        eligibilityResults: [
          {
            deviceId: 'testbed-1',
            isEligible: true,
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
            subDeviceResults: [
              {deviceId: 'sub-1', isEligible: true},
              {deviceId: 'sub-2', isEligible: true},
            ],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        isSubDevice: false,
      });
      component.form.get('enableFlash')?.setValue(true);
      tickAndDetectChanges();
      return Array.from(
        queryDialogRoot().querySelectorAll<HTMLElement>(
          '#rc-flash-subdevice .flash-subdevice-chip',
        ),
      );
    }

    /** Returns whether each chip shows its check mark. */
    function checkMarksShown(chips: HTMLElement[]): boolean[] {
      return chips.map(
        (chip) =>
          getComputedStyle(chip.querySelector('.flash-subdevice-check')!)
            .display !== 'none',
      );
    }

    it('shows a check mark on the chosen chip only', () => {
      const chips = openFlashChips();

      expect(checkMarksShown(chips)).toEqual([true, false]);
    });

    it('fills the chosen chip only', () => {
      const chips = openFlashChips();

      expect(
        chips.map((chip) => getComputedStyle(chip).backgroundColor),
      ).toEqual(['rgb(194, 231, 255)', 'rgb(248, 250, 253)']);
    });

    it('does not draw the radio inputs', () => {
      const chips = openFlashChips();

      expect(
        chips.map(
          (chip) => getComputedStyle(chip.querySelector('input')!).opacity,
        ),
      ).toEqual(['0', '0']);
    });

    it('keeps the chips a radio group of radio inputs', () => {
      const chips = openFlashChips();

      expect(chips[0].parentElement!.getAttribute('role')).toBe('radiogroup');
      expect(chips.map((chip) => chip.querySelector('input')!.type)).toEqual([
        'radio',
        'radio',
      ]);
    });

    it('moves the check mark to the chip that is clicked', () => {
      const chips = openFlashChips();

      chips[1].click();
      tickAndDetectChanges();

      expect(checkMarksShown(chips)).toEqual([false, true]);
      expect(component.form.get('flash.subDeviceId')?.value).toBe('sub-2');
    });
  });

  it('removes skipped devices and updates the warning and button label', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Not IDLE',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(component.skippedDevicesWarningMessage()).toBe(
      '1 of 2 devices will be skipped. The session starts on the ready one.',
    );

    // Only the skipped row can be removed.
    const removeButtons =
      queryDialogRoot().querySelectorAll<HTMLButtonElement>(
        '.remove-device-btn',
      );
    expect(removeButtons.length).toBe(1);
    removeButtons[0].click();
    tickAndDetectChanges();

    expect(component.deviceList().map((item) => item.summary.id)).toEqual([
      'device-1',
    ]);
    expect(component.skippedDevicesWarningMessage()).toBe('');
    expect(component.primaryButtonLabel()).toBe('Start 3h session');
    expect(queryDialogRoot().querySelector('.remove-device-btn')).toBeNull();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('keeps the ready rows and their Run as choices after removing a skipped device', () => {
    const ready = (deviceId: string) => ({
      deviceId,
      isEligible: true,
      runAsOptions: [candidate('group-a'), candidate('user1')],
      supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
    });
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        ready('device-1'),
        {
          deviceId: 'device-2',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Device is busy',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
        ready('device-3'),
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('group-a'), candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    // Ready devices are listed first, so device-3 is the second row.
    component.setDeviceRunAs('device-3', 'user1');
    component.form.controls['proxyType'].setValue(DeviceProxyType.ADB_ONLY);
    tickAndDetectChanges();
    expect(component.runAsBarStatusText()).toBe(
      'Using different identities per device',
    );

    queryDialogRoot()
      .querySelector<HTMLButtonElement>('.remove-device-btn')!
      .click();
    tickAndDetectChanges();

    expect(component.deviceList().length).toBe(2);
    expect(component.runAsBarStatusText()).toBe(
      'Using different identities per device',
    );
    expect(component.commonProxyModes).toEqual([DeviceProxyType.ADB_ONLY]);
    component.startSession();
    expect(dialogRef.close).toHaveBeenCalledOnceWith(
      jasmine.objectContaining({
        proxyType: DeviceProxyType.ADB_ONLY,
        deviceConfigs: [
          jasmine.objectContaining({deviceId: 'device-1', runAs: 'group-a'}),
          jasmine.objectContaining({deviceId: 'device-3', runAs: 'user1'}),
        ],
      }),
    );
  });

  it('formats Advanced settings summary without middle dots and resets customized values', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.SSH],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.SSH],
      },
      isSubDevice: false,
    });

    expect(component.advancedSummary()).toBe(
      'Connection proxy and stream quality',
    );
    expect(component.advancedSummary()).not.toMatch(/[\u00b7\u2022]/);

    component.form.get('proxyType')?.setValue(DeviceProxyType.SSH);
    component.setVideoResolution('HIGH');
    component.form.get('limitVideoSize')?.setValue(true);
    tickAndDetectChanges();

    expect(component.advancedSummary()).toBe(
      'SSH proxy, High quality, 1024px cap',
    );
    expect(component.advancedSummary()).not.toMatch(/[\u00b7\u2022]/);
    expect(component.isAdvancedCustomized()).toBeTrue();

    component.resetAdvancedSettings();
    tickAndDetectChanges();

    expect(component.advancedSummary()).toBe(
      'Connection proxy and stream quality',
    );
    expect(component.isAdvancedCustomized()).toBeFalse();
  });

  it('resets a box that is still being typed in when a preset equal to the current duration is chosen', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    typeDuration('m', '70');
    tickAndDetectChanges();

    component.updateDuration(180);
    tickAndDetectChanges();
    expect(queryDurationBox('m').value).toBe('0');
  });

  it('starts session on Enter only when focus is outside interactive controls', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    const inputEl = queryDialogRoot().querySelector('#rc-duration-h')!;
    inputEl.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    expect(dialogRef.close).not.toHaveBeenCalled();

    const selectEl = queryDialogRoot().querySelector('#rc-run-as-single')!;
    selectEl.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    expect(dialogRef.close).not.toHaveBeenCalled();

    const containerEl = queryDialogRoot().querySelector('.rc-modal-container')!;
    containerEl.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  describe('Escape', () => {
    /** Opens a single device that has a Run as select. */
    function openDevice(): void {
      initComponent({
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            runAsOptions: [user('user1'), group('group-a')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [user('user1'), group('group-a')],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      });
    }

    /** Presses Escape on the page, which is where the overlays listen. */
    function pressEscape(modifiers: KeyboardEventInit = {}): void {
      document.body.dispatchEvent(
        new KeyboardEvent('keydown', {
          key: 'Escape',
          bubbles: true,
          ...modifiers,
        }),
      );
    }

    it('closes the dialog without a request', () => {
      openDevice();

      pressEscape();

      expect(dialogRef.close).toHaveBeenCalledOnceWith();
    });

    it('does not close the dialog while a modifier key is held', () => {
      openDevice();

      pressEscape({shiftKey: true});

      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('closes an open select panel and leaves the dialog open', async () => {
      openDevice();
      const select = await loadSelectHarness('rc-run-as-single');
      await select.open();

      await closeSelect(select);

      expect(await select.isOpen()).toBeFalse();
      expect(dialogRef.close).not.toHaveBeenCalled();
    });
  });

  it('shows the device count and host in the subtitle for a standalone device', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
      hostName: 'host-a.example.com',
    });

    expect(component.dialogSubtitle()).toBe('1 device on host-a.example.com');
  });

  it('shows the testbed subtitle for a testbed and collapses sub-devices when opening Advanced settings', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 9', types: []},
            {id: 'sub-2', model: 'Pixel 8', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {deviceId: 'sub-2', isEligible: true},
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
      hostName: 'host-a.example.com',
    });

    expect(component.dialogSubtitle()).toBe('1 testbed on host-a.example.com');
    expect(component.subDevicesExpanded()).toBeTrue();

    component.toggleAdvancedSettings();
    tickAndDetectChanges();
    expect(component.showAdvancedSettings()).toBeTrue();
    expect(component.subDevicesExpanded()).toBeFalse();

    component.toggleAdvancedSettings();
    tickAndDetectChanges();
    expect(component.showAdvancedSettings()).toBeFalse();
  });

  it('resolves sub-device target summary and single-device subtitle when isSubDevice is true', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 9', types: []},
            {id: 'sub-2', model: 'Pixel 8', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'sub-2',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: true,
      hostName: 'host-a.example.com',
    });

    expect(component.deviceList()[0].summary.id).toBe('sub-2');
    expect(component.deviceList()[0].summary.model).toBe('Pixel 8');
    expect(component.dialogSubtitle()).toBe('1 device on host-a.example.com');
  });

  it('shows the device count and host in the subtitle for several devices', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
      hostName: 'host-a.example.com',
    });

    expect(component.dialogSubtitle()).toBe('2 devices on host-a.example.com');
  });

  describe('section label and documentation link', () => {
    const singleDevice = {
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    };

    function queryText(selector: string): string {
      return (
        queryDialogRoot().querySelector(selector)?.textContent?.trim() ?? ''
      );
    }

    it('labels a single device as the target device without a count', () => {
      initComponent(singleDevice);

      expect(queryText('.gm3-section-label')).toBe('Target device');
      expect(queryDialogRoot().querySelector('.count-pill')).toBeNull();
    });

    it('labels several devices as the target devices with their count', () => {
      initComponent({
        ...singleDevice,
        devices: [
          ...singleDevice.devices,
          {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          ...singleDevice.eligibilityResults,
          {...singleDevice.eligibilityResults[0], deviceId: 'device-2'},
        ],
      });

      expect(queryText('.gm3-section-label')).toBe('Target devices');
      expect(queryText('.count-pill')).toBe('2');
    });

    it('labels a single testbed as the target testbed without a count', () => {
      initComponent({
        ...singleDevice,
        devices: [
          {
            id: 'device-1',
            model: 'Testbed',
            isTestbed: true,
            subDevices: [{id: 'sub-1', model: 'Pixel 9', types: []}],
          },
        ],
        eligibilityResults: [
          {
            ...singleDevice.eligibilityResults[0],
            subDeviceResults: [{deviceId: 'sub-1', isEligible: true}],
          },
        ],
      });

      expect(queryText('.gm3-section-label')).toBe('Target testbed');
      expect(queryDialogRoot().querySelector('.count-pill')).toBeNull();
    });

    it('shows no model text for a single device without a model', () => {
      initComponent({
        ...singleDevice,
        devices: [
          {id: 'device-1', model: '', isTestbed: false, subDevices: []},
        ],
      });

      expect(queryDialogRoot().querySelector('.device-model')).toBeNull();
      expect(queryText('.device-ready-status')).toBe('Ready');
    });

    it('describes the flash build option in one sentence', () => {
      initComponent(singleDevice);
      let expected = 'Install an Android build onto ready devices only';

      expect(
        queryText('.disclosure-switch-row .disclosure-subtitle').replace(
          /\s+/g,
          ' ',
        ),
      ).toBe(expected);
    });
  });

  it('offers only duration chips within the maximum session duration', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 6,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    expect(component.durationChips.map((c) => c.value)).toEqual([
      60, 120, 180, 360,
    ]);
  });

  it('shows no skipped devices warning when all devices are ready', () => {
    const eligible = (deviceId: string) => ({
      deviceId,
      isEligible: true,
      runAsOptions: [],
      supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
    });
    const sessionOptions = {
      maxDurationHours: 12,
      commonRunAsOptions: [],
      commonProxyTypes: [DeviceProxyType.ADB_ONLY],
    };

    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [eligible('device-1')],
      sessionOptions,
      isSubDevice: false,
    });
    expect(component.skippedDevicesWarningMessage()).toBe('');

    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [eligible('device-1'), eligible('device-2')],
      sessionOptions,
      isSubDevice: false,
    });
    expect(component.skippedDevicesWarningMessage()).toBe('');
  });

  it('clamps duration updates to the allowed minimum and maximum', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });

    component.updateDuration(5);
    tickAndDetectChanges();
    expect(component.form.get('durationMinutes')?.value).toBe(10);

    component.updateDuration(999);
    tickAndDetectChanges();
    expect(component.form.get('durationMinutes')?.value).toBe(180);
    expect(queryDialogRoot().textContent).toContain(
      'a shared pool device is included',
    );
    expect(component.durationChips.map((c) => c.value)).toEqual([
      30, 60, 90, 120, 180,
    ]);
  });

  it('names the ready sub-devices on the primary button only for a single testbed that skips some', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 9', types: []},
            {id: 'sub-2', model: 'Pixel 8', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {deviceId: 'sub-2', isEligible: true},
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    expect(component.primaryButtonLabel()).toBe('Start 3h session');

    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 9', types: []},
            {id: 'sub-2', model: 'Pixel 8', types: []},
          ],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {
              deviceId: 'sub-2',
              isEligible: false,
              ineligibilityReason: {
                code: 'ACID_NOT_SUPPORTED',
                message: 'No eligible Acid dimension',
              },
            },
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    expect(component.primaryButtonLabel()).toBe(
      'Start session on 1 sub-device',
    );

    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    expect(component.primaryButtonLabel()).toBe('Start 2 sessions');
    expect(queryDialogRoot().textContent).toContain(
      'Maximum session duration is 3 hours because a shared pool device is included.',
    );
  });

  it('computes isAllDefaultIdentities for explicit and empty candidate cases', () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    expect(component.isAllDefaultIdentities).toBeFalse();

    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    expect(component.isAllDefaultIdentities).toBeTrue();
  });

  describe('Run as options', () => {
    /**
     * Returns the data of a single ready device. Its Run as options are also
     * the common ones, as the backend returns them for one eligible device.
     */
    function singleDeviceData(
      runAsOptions: RunAsCandidate[],
    ): DialogDataFixture {
      return {
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            runAsOptions,
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: runAsOptions,
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        isSubDevice: false,
      };
    }

    function multiDeviceData(): DialogDataFixture {
      return {
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
          {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            runAsOptions: [user('user1'), group('group-a'), group('group-b')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
          {
            deviceId: 'device-2',
            isEligible: true,
            runAsOptions: [user('user1'), group('group-b'), group('group-a')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [
            user('user1'),
            group('group-a'),
            group('group-b'),
          ],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        isSubDevice: false,
      };
    }

    /** Returns the name and leading icon shown in a Run as menu row. */
    function readMenuRow(element: Element): RunAsMenuRow {
      const name = element.querySelector('.gm3-option-name')!;
      return {
        name: name.textContent!.trim(),
        icon:
          element
            .querySelector('.gm3-option-icon')
            ?.getAttribute('data-mat-icon-name') ?? '',
      };
    }

    /** Opens the select, returns its visible menu rows, and closes it again. */
    async function readMenuRows(id: string): Promise<RunAsMenuRow[]> {
      const select = await loadSelectHarness(id);
      await select.open();
      const rows = Array.from(
        document.querySelectorAll('.gm3-select-panel .gm3-option'),
        readMenuRow,
      );
      await closeSelect(select);
      return rows;
    }

    /** Returns the identity name shown in the closed select trigger. */
    function readSelectValue(id: string): string {
      return queryDialogRoot()
        .querySelector(`#${id} .gm3-select-value-name`)!
        .textContent!.trim();
    }

    /** Returns the option values of the given select. */
    function queryOptionValues(id: string): string[] {
      return querySelect(id)
        .options.filter((option) => !option.disabled)
        .map((option) => option.value);
    }

    /** Clicks the bottom bar button that toggles follow vs. per-device mode. */
    function clickRunAsModeButton(): void {
      const btn = queryDialogRoot().querySelector<HTMLButtonElement>(
        '#rc-run-as-mode-btn',
      )!;
      btn.click();
      tickAndDetectChanges();
    }

    it('lists Default, then the candidates with their names, tooltips and icons for a single device', async () => {
      initComponent(
        singleDeviceData([user('user1'), group('group-a'), group('group-b')]),
      );

      const select = await loadSelectHarness('rc-run-as-single');
      await select.open();
      const optionEls = Array.from(
        document.querySelectorAll('.gm3-select-panel .gm3-option'),
      );
      const rows = optionEls.map(readMenuRow);
      const ariaLabels = optionEls.map((el) => el.getAttribute('aria-label'));
      await closeSelect(select);

      expect(rows).toEqual([
        {name: 'Default', icon: ''},
        {name: 'user1', icon: 'person'},
        {name: 'group-a', icon: 'group'},
        {name: 'group-b', icon: 'group'},
      ]);
      expect(ariaLabels).toEqual([
        'Default',
        'user1',
        'group-a (MDB group)',
        'group-b (MDB group)',
      ]);
      expect(queryOptionValues('rc-run-as-single')).toEqual([
        '',
        'user1',
        'group-a',
        'group-b',
      ]);
    });

    it('explains Default and checks only the selected row in the menu', async () => {
      initComponent(singleDeviceData([user('user1'), group('group-a')]));
      const select = await loadSelectHarness('rc-run-as-single');

      await select.open();

      const rows = Array.from(
        document.querySelectorAll('.gm3-select-panel .gm3-option'),
      );
      expect(
        rows.map(
          (row) =>
            row.querySelector('.gm3-option-description')?.textContent?.trim() ??
            '',
        ),
      ).toEqual(['ACID picks from the device owners', '', '']);
      expect(
        rows.map(
          (row) =>
            getComputedStyle(row.querySelector('.gm3-option-check')!)
              .visibility,
        ),
      ).toEqual(['hidden', 'visible', 'hidden']);
      await closeSelect(select);
    });

    it('selects an identity from the menu and shows only its name in the closed field', async () => {
      initComponent(singleDeviceData([user('user1'), group('group-a')]));
      const select = await loadSelectHarness('rc-run-as-single');

      await select.clickOptions({text: /^group-a$/});
      tickAndDetectChanges();

      expect(component.runAsFor('device-1')).toBe('group-a');
      expect(readSelectValue('rc-run-as-single')).toBe('group-a');
      expect(
        queryDialogRoot().querySelector('#rc-run-as-single .gm3-option-icon'),
      ).toBeNull();
      expect(queryTooltip('rc-run-as-single')).toBe('group-a (MDB group)');
      expect(await select.isOpen()).toBeFalse();
    });

    it('shows the selected single-device identity name and tooltip', async () => {
      initComponent(singleDeviceData([user('user1'), group('group-a')]));
      await applyInitialSelectValues();

      expect(component.runAsFor('device-1')).toBe('user1');
      expect(readSelectValue('rc-run-as-single')).toBe('user1');
      expect(queryTooltip('rc-run-as-single')).toBe('user1');

      component.setDeviceRunAs('device-1', 'group-a');
      tickAndDetectChanges();

      expect(readSelectValue('rc-run-as-single')).toBe('group-a');
      expect(queryTooltip('rc-run-as-single')).toBe('group-a (MDB group)');

      component.setDeviceRunAs('device-1', '');
      tickAndDetectChanges();

      expect(readSelectValue('rc-run-as-single')).toBe('Default');
      expect(queryTooltip('rc-run-as-single')).toBe('Default');
    });

    it('lists the per-device and Run all as options in the order of the backend', async () => {
      initComponent(multiDeviceData());

      expect(await readMenuRows('rc-global-run-as')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'user1', icon: 'person'},
        {name: 'group-a', icon: 'group'},
        {name: 'group-b', icon: 'group'},
      ]);
      expect(queryOptionValues('rc-global-run-as')).toEqual([
        '',
        'user1',
        'group-a',
        'group-b',
      ]);

      clickRunAsModeButton();

      expect(await readMenuRows('rc-run-as-0')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'user1', icon: 'person'},
        {name: 'group-a', icon: 'group'},
        {name: 'group-b', icon: 'group'},
      ]);
      expect(await readMenuRows('rc-run-as-1')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'user1', icon: 'person'},
        {name: 'group-b', icon: 'group'},
        {name: 'group-a', icon: 'group'},
      ]);
    });

    it('opens multi-device dialog in follow layout with bottom Run as bar and hidden row pickers', async () => {
      initComponent(multiDeviceData());
      await applyInitialSelectValues();
      const root = queryDialogRoot();

      expect(
        root.querySelector('.section-header-row #rc-global-run-as'),
      ).toBeNull();
      expect(root.querySelector('#rc-run-as-0')).toBeNull();
      expect(root.querySelector('#rc-run-as-1')).toBeNull();
      expect(root.querySelector('#rc-run-as-bar')).not.toBeNull();
      expect(readSelectValue('rc-global-run-as')).toBe('user1');
      expect(queryTooltip('rc-global-run-as')).toBe('user1');
      expect(
        root.querySelector('#rc-run-as-mode-btn')!.textContent!.trim(),
      ).toBe('Set per device');

      const globalSelect = await loadSelectHarness('rc-global-run-as');
      await globalSelect.clickOptions({text: /^group-a$/});
      tickAndDetectChanges();

      expect(readSelectValue('rc-global-run-as')).toBe('group-a');
      expect(queryTooltip('rc-global-run-as')).toBe('group-a (MDB group)');
      component.startSession();
      expect(dialogRef.close).toHaveBeenCalledOnceWith(
        jasmine.objectContaining({
          deviceConfigs: [
            jasmine.objectContaining({deviceId: 'device-1', runAs: 'group-a'}),
            jasmine.objectContaining({deviceId: 'device-2', runAs: 'group-a'}),
          ],
        }),
      );
    });

    it('switches to per-device mode, shows mixed status, and restores opening identity via Use same for all', async () => {
      initComponent(multiDeviceData());
      await applyInitialSelectValues();
      const root = queryDialogRoot();

      clickRunAsModeButton();
      await applyInitialSelectValues();

      expect(root.querySelector('#rc-global-run-as')).toBeNull();
      expect(root.querySelector('#rc-run-as-0')).not.toBeNull();
      expect(root.querySelector('#rc-run-as-1')).not.toBeNull();
      expect(root.querySelector('#rc-run-as-status')!.textContent!.trim()).toBe(
        'Setting Run as per device',
      );
      expect(
        root.querySelector('#rc-run-as-mode-btn')!.textContent!.trim(),
      ).toBe('Use same for all');

      component.setDeviceRunAs('device-2', 'group-b');
      tickAndDetectChanges();

      expect(root.querySelector('#rc-global-run-as')).toBeNull();
      expect(root.querySelector('#rc-run-as-status')!.textContent!.trim()).toBe(
        'Using different identities per device',
      );
      expect(queryTooltip('rc-run-as-1')).toBe('group-b (MDB group)');

      clickRunAsModeButton();
      await applyInitialSelectValues();

      expect(root.querySelector('#rc-run-as-0')).toBeNull();
      expect(root.querySelector('#rc-run-as-1')).toBeNull();
      expect(readSelectValue('rc-global-run-as')).toBe('user1');
      expect(component.runAsFor('device-1')).toBe('user1');
      expect(component.runAsFor('device-2')).toBe('user1');
      expect(
        root.querySelector('#rc-run-as-mode-btn')!.textContent!.trim(),
      ).toBe('Set per device');
    });

    it('keeps a matching per-device choice when collapsing back via Use same for all', async () => {
      initComponent(multiDeviceData());
      await applyInitialSelectValues();

      clickRunAsModeButton();
      component.setDeviceRunAs('device-1', 'group-a');
      component.setDeviceRunAs('device-2', 'group-a');
      tickAndDetectChanges();

      expect(
        queryDialogRoot()
          .querySelector('#rc-run-as-status')!
          .textContent!.trim(),
      ).toBe('Setting Run as per device');

      clickRunAsModeButton();
      await applyInitialSelectValues();

      expect(readSelectValue('rc-global-run-as')).toBe('group-a');
      expect(component.runAsFor('device-1')).toBe('group-a');
      expect(component.runAsFor('device-2')).toBe('group-a');
    });

    it('opens in per-device mode with a status note and no toggle when ready devices share no identity', async () => {
      initComponent({
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
          {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            runAsOptions: [user('user1')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
          {
            deviceId: 'device-2',
            isEligible: true,
            runAsOptions: [group('group-b')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        isSubDevice: false,
      });
      await applyInitialSelectValues();
      const root = queryDialogRoot();

      expect(root.querySelector('#rc-run-as-0')).not.toBeNull();
      expect(root.querySelector('#rc-run-as-1')).not.toBeNull();
      expect(root.querySelector('#rc-global-run-as')).toBeNull();
      expect(root.querySelector('#rc-run-as-mode-btn')).toBeNull();
      expect(root.querySelector('#rc-run-as-status')!.textContent!.trim()).toBe(
        'No shared identity across devices',
      );
      expect(readSelectValue('rc-run-as-0')).toBe('Default');
      expect(readSelectValue('rc-run-as-1')).toBe('Default');
    });

    it('shows the row picker and no Run all as bar when only one of several devices is ready', async () => {
      initComponent({
        devices: [
          {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
          {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            runAsOptions: [user('user1'), group('group-a')],
            supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          },
          {
            deviceId: 'device-2',
            isEligible: false,
            ineligibilityReason: {code: 'DEVICE_NOT_IDLE', message: 'Not IDLE'},
            supportedProxyTypes: [],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [user('user1'), group('group-a')],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
        isSubDevice: false,
      });
      await applyInitialSelectValues();
      const root = queryDialogRoot();

      expect(root.querySelector('#rc-run-as-bar')).toBeNull();
      expect(readSelectValue('rc-run-as-0')).toBe('user1');
      expect(queryOptionValues('rc-run-as-0')).toEqual([
        '',
        'user1',
        'group-a',
      ]);
    });

    it('shows a candidate of unspecified type without an icon', async () => {
      initComponent(
        singleDeviceData([
          {
            name: 'service-account',
            tooltip: 'service-account',
            type: RunAsCandidateType.TYPE_UNSPECIFIED,
          },
          user('user1'),
        ]),
      );

      expect(await readMenuRows('rc-run-as-single')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'service-account', icon: ''},
        {name: 'user1', icon: 'person'},
      ]);
    });

    it('shows the tooltip of the candidate as the backend gives it', async () => {
      initComponent(
        singleDeviceData([
          {
            name: 'group-a',
            tooltip: 'Team A (rotation)',
            type: RunAsCandidateType.GROUP,
          },
        ]),
      );
      await applyInitialSelectValues();

      expect(readSelectValue('rc-run-as-single')).toBe('group-a');
      expect(queryTooltip('rc-run-as-single')).toBe('Team A (rotation)');
    });

    it('does not reorder the candidates of a device', async () => {
      initComponent(
        singleDeviceData([group('group-b'), user('user1'), group('group-a')]),
      );

      expect(await readMenuRows('rc-run-as-single')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'group-b', icon: 'group'},
        {name: 'user1', icon: 'person'},
        {name: 'group-a', icon: 'group'},
      ]);
    });

    it('does not reorder the common candidates', async () => {
      const data = multiDeviceData();
      // The backend lists the common candidates in the order of the first
      // device.
      const commonRunAsOptions = [group('group-b'), group('group-a')];
      data.eligibilityResults[0].runAsOptions = commonRunAsOptions;
      data.sessionOptions.commonRunAsOptions = commonRunAsOptions;

      initComponent(data);

      expect(await readMenuRows('rc-global-run-as')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'group-b', icon: 'group'},
        {name: 'group-a', icon: 'group'},
      ]);
    });

    it('describes the candidates the same way whoever is signed in', async () => {
      // The signed-in user is the candidate that the backend calls a group.
      TestBed.overrideProvider(APP_DATA, {
        useValue: {email: 'group-a@google.com'},
      });

      initComponent(singleDeviceData([user('user1'), group('group-a')]));

      expect(await readMenuRows('rc-run-as-single')).toEqual([
        {name: 'Default', icon: ''},
        {name: 'user1', icon: 'person'},
        {name: 'group-a', icon: 'group'},
      ]);
    });
  });

  it('selects a Connection proxy from its menu and shows the choice in the select', async () => {
    initComponent({
      devices: [
        {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [],
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
      isSubDevice: false,
    });
    component.toggleAdvancedSettings();
    tickAndDetectChanges();
    const select = await loadSelectHarness('rc-proxy-type');

    expect(await select.getValueText()).toBe('Auto (Default)');

    await select.clickOptions({text: 'ADB Console'});
    tickAndDetectChanges();

    expect(component.form.controls['proxyType'].value).toBe(
      DeviceProxyType.ADB_ONLY,
    );
    expect(await select.getValueText()).toBe('ADB Console');
  });

  it('filters DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED from commonProxyModes so Auto (Default) is not duplicated', async () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [{id: 'sub-1', model: 'Pixel 9', types: []}],
        },
        {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
          subDeviceResults: [{deviceId: 'sub-1', isEligible: true}],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [
            DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
            DeviceProxyType.ADB_ONLY,
          ],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
      },
      isSubDevice: false,
    });

    expect(component.commonProxyModes).toEqual([]);

    component.toggleAdvancedSettings();
    tickAndDetectChanges();
    const select = await loadSelectHarness('rc-proxy-type');
    await select.open();
    const options = await select.getOptions();
    expect(await Promise.all(options.map((o) => o.getText()))).toEqual([
      'Auto (Default)',
    ]);
    await select.close();
  });

  it('shows nested sub-devices and sub-device count button when a ready testbed is paired with a skipped device', () => {
    initComponent({
      devices: [
        {
          id: 'testbed-1',
          model: 'Testbed',
          isTestbed: true,
          subDevices: [
            {id: 'sub-1', model: 'Pixel 8', types: []},
            {id: 'sub-2', model: 'Pixel 6', types: []},
            {id: 'sub-3', model: 'Unknown', types: []},
          ],
        },
        {
          id: 'device-busy',
          model: 'Pixel 7',
          isTestbed: false,
          subDevices: [],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'testbed-1',
          isEligible: true,
          runAsOptions: [candidate('user1')],
          supportedProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
          subDeviceResults: [
            {deviceId: 'sub-1', isEligible: true},
            {
              deviceId: 'sub-2',
              isEligible: false,
              ineligibilityReason: {
                code: 'ACID_NOT_SUPPORTED',
                message: 'No eligible Acid dimension',
              },
            },
            {
              deviceId: 'sub-3',
              isEligible: false,
              ineligibilityReason: {
                code: 'ACID_NOT_SUPPORTED',
                message: 'No eligible Acid dimension',
              },
            },
          ],
        },
        {
          deviceId: 'device-busy',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Not IDLE',
          },
          runAsOptions: [],
          supportedProxyTypes: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [candidate('user1')],
        commonProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
      },
      isSubDevice: false,
    });

    const root = queryDialogRoot();
    const deviceRows = root.querySelectorAll('.multi-device-list .device-row');
    expect(deviceRows.length).toBe(2);

    const readyRow = deviceRows[0];
    expect(readyRow.querySelector('.sub-device-section')).not.toBeNull();
    expect(
      readyRow.querySelector('.sub-device-ready-pill')?.textContent?.trim(),
    ).toBe('1 of 3 ready');
    expect(readyRow.querySelectorAll('.sub-device-row').length).toBe(3);
    expect(
      readyRow.querySelector('.sub-device-warning span')?.textContent?.trim(),
    ).toBe(
      '2 of 3 sub-devices will be skipped. The session uses the ready one.',
    );
    expect(component.primaryButtonLabel()).toBe(
      'Start session on 1 sub-device',
    );
    expect(component.skippedDevicesWarningMessage()).toBe(
      '1 of 2 devices will be skipped. The session starts on the ready one.',
    );

    // Collapsing the nested drawer hides the sub-device rows.
    readyRow.querySelector<HTMLButtonElement>('.sub-device-toggle')!.click();
    tickAndDetectChanges();
    expect(readyRow.querySelectorAll('.sub-device-row').length).toBe(0);

    // Removing the skipped device keeps the same primary button label.
    deviceRows[1]
      .querySelector<HTMLButtonElement>('.remove-device-btn')!
      .click();
    tickAndDetectChanges();
    expect(root.querySelector('.single-device-card')).not.toBeNull();
    expect(component.primaryButtonLabel()).toBe(
      'Start session on 1 sub-device',
    );
  });

  it('clears flash validation and disables flash group when enableFlash is turned off', () => {
    initComponent({
      devices: [
        {
          id: 'device-1',
          model: 'Pixel 9',
          isTestbed: false,
          subDevices: [],
        },
      ],
      eligibilityResults: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_AND_VIDEO],
        },
      ],
      sessionOptions: {
        maxDurationHours: 12,
        commonRunAsOptions: [],
        commonProxyTypes: [DeviceProxyType.ADB_AND_VIDEO],
      },
    });

    expect(component.missingBuildFieldsMessage()).toBe('');

    component.form.controls['enableFlash'].setValue(true);
    tickAndDetectChanges();
    expect(component.canStartSession()).toBeFalse();
    expect(component.missingBuildFieldsMessage()).toContain('Enter a');

    component.form.controls['enableFlash'].setValue(false);
    tickAndDetectChanges();
    expect(component.form.controls['flash'].disabled).toBeTrue();
    expect(component.missingBuildFieldsMessage()).toBe('');
    expect(component.canStartSession()).toBeTrue();
  });

  it('prefixes end time with Tomorrow when the session crosses midnight', () => {
    jasmine.clock().install();
    try {
      jasmine.clock().mockDate(new Date(2026, 0, 1, 23, 0, 0));
      initComponent({
        devices: [
          {
            id: 'device-1',
            model: 'Pixel 9',
            isTestbed: false,
            subDevices: [],
          },
        ],
        eligibilityResults: [
          {
            deviceId: 'device-1',
            isEligible: true,
            supportedProxyTypes: [DeviceProxyType.ADB_AND_VIDEO],
          },
        ],
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [],
          commonProxyTypes: [DeviceProxyType.ADB_AND_VIDEO],
        },
      });

      expect(
        queryDialogRoot()
          .querySelector('.end-time-indicator')
          ?.textContent?.trim(),
      ).toContain('Ends at Tomorrow,');
      closeAndDestroy();
    } finally {
      jasmine.clock().uninstall();
    }
  });
});
