import {TestBed} from '@angular/core/testing';
import {MatDialog} from '@angular/material/dialog';
import {of, throwError} from 'rxjs';

import {
  CheckRemoteControlEligibilityResponse,
  DeviceProxyType,
  EligibilityStatus,
  RemoteControlDevicesRequest,
  RemoteControlDevicesResponse,
  RunAsCandidate,
  RunAsCandidateType,
} from '../../core/models/host_overview';
import {HOST_SERVICE, HostService} from '../../core/services/host/host_service';
import {ConfirmDialog} from '../components/confirm_dialog/confirm_dialog';
import {RemoteControlDialog} from '../components/remote_control/dialog/remote_control_dialog';
import {ConnectionErrorContent} from '../components/remote_control/feedback/connection_error_content';
import {IncompatibleDevicesContent} from '../components/remote_control/feedback/incompatible_devices_content';
import {RemoteControlService} from './remote_control_service';
import {SnackBarService} from './snackbar_service';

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

describe('RemoteControlService', () => {
  let service: RemoteControlService;
  let hostServiceSpy: jasmine.SpyObj<HostService>;
  let dialogSpy: jasmine.SpyObj<MatDialog>;
  let snackBarSpy: jasmine.SpyObj<SnackBarService>;

  beforeEach(() => {
    spyOn(window, 'open');
    dialogSpy = jasmine.createSpyObj('MatDialog', ['open']);
    snackBarSpy = jasmine.createSpyObj('SnackBarService', [
      'showError',
      'showSuccess',
    ]);
    hostServiceSpy = jasmine.createSpyObj('HostService', [
      'checkRemoteControlEligibility',
      'remoteControlDevices',
    ]);

    TestBed.configureTestingModule({
      providers: [
        RemoteControlService,
        {provide: HOST_SERVICE, useValue: hostServiceSpy},
        {provide: MatDialog, useValue: dialogSpy},
        {provide: SnackBarService, useValue: snackBarSpy},
      ],
    });

    service = TestBed.inject(RemoteControlService);
  });

  it('is created', () => {
    expect(service).toBeTruthy();
  });

  it('shows ConnectionError dialog with mapped capabilities when no common proxy exists', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      {id: 'device-4', model: 'Pixel 7', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_NO_COMMON_PROXY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.SSH],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-3',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Not IDLE',
          },
          supportedProxyTypes: [DeviceProxyType.VIDEO],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-4',
          isEligible: true,
          supportedProxyTypes: ['FUTURE_PROXY_TYPE' as DeviceProxyType],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(hostServiceSpy.checkRemoteControlEligibility).toHaveBeenCalled();
    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
      }),
    );
    const dialogConfig = dialogSpy.open.calls.mostRecent().args[1] as {
      data: {
        title: string;
        contentComponent: unknown;
        contentComponentInputs: Record<string, unknown>;
      };
    };
    expect(dialogConfig.data.title).toBe('Connection Error');
    expect(dialogConfig.data.contentComponent).toBe(ConnectionErrorContent);
    expect(dialogConfig.data.contentComponentInputs).toEqual({
      'capabilitiesList': [
        {id: 'device-1', modes: 'ADB Console'},
        {id: 'device-2', modes: 'SSH'},
        {id: 'device-4', modes: 'Unknown'},
      ],
    });
  });

  it('shows error snackbar when 0 devices are selected', () => {
    service.startRemoteControl('test-host', []).subscribe();

    expect(snackBarSpy.showError).toHaveBeenCalledWith(
      'Please select at least one device.',
    );
  });

  it('shows error snackbar when more than 3 devices are selected', () => {
    const devices = [
      {id: 'd1', model: 'm', isTestbed: false, subDevices: []},
      {id: 'd2', model: 'm', isTestbed: false, subDevices: []},
      {id: 'd3', model: 'm', isTestbed: false, subDevices: []},
      {id: 'd4', model: 'm', isTestbed: false, subDevices: []},
    ];

    service.startRemoteControl('test-host', devices).subscribe();

    expect(snackBarSpy.showError).toHaveBeenCalledWith(
      'Can not remote control more than 3 devices at the same time.',
    );
  });

  it('shows IncompatibleDevices dialog when all selected devices are ineligible', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_DEVICES_INELIGIBLE,
      results: [
        {
          deviceId: 'device-1',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Device is busy',
          },
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
        data: jasmine.objectContaining({
          title: 'Unable to Start Remote Control',
          contentComponent: IncompatibleDevicesContent,
          primaryButtonLabel: 'Close',
        }),
      }),
    );
  });

  it('opens RemoteControlDialog directly when READY includes partially ineligible devices and launches ready devices', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.READY,
      sessionOptions: {
        commonProxyTypes: [DeviceProxyType.SSH],
        commonRunAsOptions: [group('group-a')],
        maxDurationHours: 12,
      },
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          runAsOptions: [user('user1'), group('group-a')],
          supportedProxyTypes: [
            DeviceProxyType.ADB_AND_VIDEO,
            DeviceProxyType.SSH,
          ],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          runAsOptions: [group('group-a'), group('group-b')],
          supportedProxyTypes: [DeviceProxyType.SSH],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-3',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Status is not IDLE.',
          },
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    const mockRequest: RemoteControlDevicesRequest = {
      deviceConfigs: [
        {deviceId: 'device-1', runAs: 'group-a', subDeviceId: ''},
        {deviceId: 'device-2', runAs: 'group-a', subDeviceId: ''},
      ],
      durationSeconds: 3600,
      proxyType: DeviceProxyType.SSH,
    };
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(mockRequest));
    dialogSpy.open.and.returnValue(mockDialogRef);

    const mockLaunchResponse: RemoteControlDevicesResponse = {
      sessions: [
        {deviceId: 'device-1', sessionUrl: 'http://session-url-1'},
        {deviceId: 'device-2', sessionUrl: 'http://session-url-2'},
      ],
    };
    hostServiceSpy.remoteControlDevices.and.returnValue(of(mockLaunchResponse));

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledOnceWith(
      RemoteControlDialog,
      jasmine.objectContaining({
        width: '640px',
        maxWidth: 'calc(100vw - 32px)',
        autoFocus: '.rc-modal-container',
        ariaLabel: 'Remote control',
        disableClose: true,
        data: jasmine.objectContaining({
          devices,
          eligibilityResults: mockResponse.results,
          hostName: 'test-host',
          sessionOptions: mockResponse.sessionOptions,
        }),
      }),
    );
    expect(hostServiceSpy.remoteControlDevices).toHaveBeenCalledOnceWith(
      'test-host',
      mockRequest,
    );
    expect(window.open).toHaveBeenCalledTimes(2);
  });

  it('shows ConnectionError dialog when status is BLOCK_NO_COMMON_PROXY with some skipped devices', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_NO_COMMON_PROXY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-2',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.SSH],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-3',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Device is busy',
          },
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
        data: jasmine.objectContaining({
          title: 'Connection Error',
          contentComponent: ConnectionErrorContent,
          contentComponentInputs: {
            capabilitiesList: [
              {id: 'device-1', modes: 'ADB Console'},
              {id: 'device-2', modes: 'SSH'},
            ],
          },
        }),
      }),
    );
  });

  it('shows AccessDenied dialog when status is BLOCK_ALL_PERMISSION_DENIED', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_ALL_PERMISSION_DENIED,
      results: [],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
        data: jasmine.objectContaining({
          title: 'Access Denied',
        }),
      }),
    );
  });

  it('opens RemoteControlDialog when READY and launches sessions directly on close', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.READY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          runAsOptions: [user('user')],
          subDeviceResults: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [user('user')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    const mockRequest: RemoteControlDevicesRequest = {
      deviceConfigs: [{deviceId: 'device-1', runAs: 'user', subDeviceId: ''}],
      durationSeconds: 3600,
      proxyType: DeviceProxyType.ADB_ONLY,
    };
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(mockRequest));
    dialogSpy.open.and.returnValue(mockDialogRef);

    const mockLaunchResponse: RemoteControlDevicesResponse = {
      sessions: [{deviceId: 'device-1', sessionUrl: 'http://session-url'}],
    };
    hostServiceSpy.remoteControlDevices.and.returnValue(of(mockLaunchResponse));

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledOnceWith(
      RemoteControlDialog,
      jasmine.any(Object),
    );
    expect(hostServiceSpy.remoteControlDevices).toHaveBeenCalledWith(
      'test-host',
      mockRequest,
    );
    expect(window.open).toHaveBeenCalled();
    const openArgs = (window.open as jasmine.Spy).calls.mostRecent().args;
    expect(openArgs[0]).toBe('http://session-url');
    expect(openArgs[1]).toBe('_blank');
    expect(snackBarSpy.showSuccess).toHaveBeenCalledWith(
      'Starting remote control session...',
    );
  });

  it('shows error snackbar when sessionUrl is missing in launch response', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.READY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          runAsOptions: [user('user')],
          subDeviceResults: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [user('user')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    const mockRequest: RemoteControlDevicesRequest = {
      deviceConfigs: [{deviceId: 'device-1', runAs: 'user', subDeviceId: ''}],
      durationSeconds: 3600,
      proxyType: DeviceProxyType.ADB_ONLY,
    };
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(mockRequest));
    dialogSpy.open.and.returnValue(mockDialogRef);

    const mockLaunchResponse: RemoteControlDevicesResponse = {
      sessions: [{deviceId: 'device-1', sessionUrl: ''}],
    };
    hostServiceSpy.remoteControlDevices.and.returnValue(of(mockLaunchResponse));

    service.startRemoteControl('test-host', devices).subscribe();

    expect(window.open).not.toHaveBeenCalled();
    expect(snackBarSpy.showError).toHaveBeenCalledOnceWith(
      'Failed to start remote control: No session URL returned for device device-1',
    );
  });

  it('shows the backend error of each device that failed to start in one snackbar', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
      {id: 'device-2', model: 'Pixel 8', isTestbed: false, subDevices: []},
      {id: 'device-3', model: 'Pixel 7', isTestbed: false, subDevices: []},
    ];
    const eligible = (deviceId: string) => ({
      deviceId,
      isEligible: true,
      supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
      runAsOptions: [user('user')],
      subDeviceResults: [],
    });
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of({
        status: EligibilityStatus.READY,
        results: devices.map((d) => eligible(d.id)),
        sessionOptions: {
          maxDurationHours: 12,
          commonRunAsOptions: [user('user')],
          commonProxyTypes: [DeviceProxyType.ADB_ONLY],
        },
      }),
    );
    const mockRequest: RemoteControlDevicesRequest = {
      deviceConfigs: devices.map((d) => ({
        deviceId: d.id,
        runAs: 'user',
        subDeviceId: '',
      })),
      durationSeconds: 3600,
      proxyType: DeviceProxyType.ADB_ONLY,
    };
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(mockRequest));
    dialogSpy.open.and.returnValue(mockDialogRef);
    hostServiceSpy.remoteControlDevices.and.returnValue(
      of({
        sessions: [
          {deviceId: 'device-1', sessionUrl: 'https://acid.example.com/1'},
          {deviceId: 'device-2', errorMessage: 'Device not found: device-2'},
          {
            deviceId: 'device-3',
            errorMessage:
              'Remote control is not supported for device: device-3',
          },
        ],
      }),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(window.open).toHaveBeenCalledTimes(1);
    expect(snackBarSpy.showError).toHaveBeenCalledOnceWith(
      'Failed to start remote control for 2 devices: Device not found: device-2; ' +
        'Remote control is not supported for device: device-3',
    );
  });

  it('shows error snackbar when checkRemoteControlEligibility fails', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      throwError(() => new Error('Network error')),
    );

    service.startRemoteControl('test-host', devices).subscribe({
      error: (err) => {
        expect(err.message).toBe('Network error');
      },
    });

    expect(snackBarSpy.showError).toHaveBeenCalledOnceWith(
      'Failed to check proxy compatibility: Network error',
    );
  });

  it('shows error snackbar when remoteControlDevices fails', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.READY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [DeviceProxyType.ADB_ONLY],
          runAsOptions: [user('user')],
          subDeviceResults: [],
        },
      ],
      sessionOptions: {
        maxDurationHours: 3,
        commonRunAsOptions: [user('user')],
        commonProxyTypes: [DeviceProxyType.ADB_ONLY],
      },
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    const mockRequest: RemoteControlDevicesRequest = {
      deviceConfigs: [{deviceId: 'device-1', runAs: 'user', subDeviceId: ''}],
      durationSeconds: 3600,
      proxyType: DeviceProxyType.ADB_ONLY,
    };
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(mockRequest));
    dialogSpy.open.and.returnValue(mockDialogRef);

    hostServiceSpy.remoteControlDevices.and.returnValue(
      throwError(() => new Error('Server error')),
    );

    service.startRemoteControl('test-host', devices).subscribe({
      error: (err) => {
        expect(err.message).toBe('Server error');
      },
    });

    // Exactly one error: the eligibility error message must not follow it.
    expect(snackBarSpy.showError).toHaveBeenCalledOnceWith(
      'Failed to start remote control: Server error',
    );
  });

  it('shows single-device ConnectionError dialog when 1 device has no common proxy', () => {
    const devices = [
      {id: 'device-1', model: 'Pixel 9', isTestbed: false, subDevices: []},
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_NO_COMMON_PROXY,
      results: [
        {
          deviceId: 'device-1',
          isEligible: true,
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
        data: jasmine.objectContaining({
          title: 'Connection Error',
          contentComponentInputs: jasmine.objectContaining({
            device: {id: 'device-1'},
            isTestbed: false,
          }),
        }),
      }),
    );
  });

  it('shows single-device ConnectionError dialog when 1 eligible device has no proxy and another is skipped', () => {
    const devices = [
      {
        id: 'device-skipped',
        model: 'Pixel 8',
        isTestbed: false,
        subDevices: [],
      },
      {
        id: 'device-no-proxy',
        model: 'Pixel 9',
        isTestbed: true,
        subDevices: [],
      },
    ];
    const mockResponse: CheckRemoteControlEligibilityResponse = {
      status: EligibilityStatus.BLOCK_NO_COMMON_PROXY,
      results: [
        {
          deviceId: 'device-skipped',
          isEligible: false,
          ineligibilityReason: {
            code: 'DEVICE_NOT_IDLE',
            message: 'Not IDLE',
          },
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'device-no-proxy',
          isEligible: true,
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ],
    };
    hostServiceSpy.checkRemoteControlEligibility.and.returnValue(
      of(mockResponse),
    );

    service.startRemoteControl('test-host', devices).subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
        data: jasmine.objectContaining({
          title: 'Connection Error',
          contentComponent: ConnectionErrorContent,
          contentComponentInputs: {
            device: {id: 'device-no-proxy'},
            isTestbed: true,
          },
        }),
      }),
    );
  });
});
