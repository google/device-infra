import {HttpClient} from '@angular/common/http';
import {inject, Injectable} from '@angular/core';
import {Observable} from 'rxjs';
import {map} from 'rxjs/operators';

import {APP_DATA, AppData} from '../../models/app_data';
import {
  DecommissionHostResponse,
  GetHostDebugInfoResponse,
  GetPopularFlagsResponse,
  HostHeaderInfo,
  LifecycleActionType,
  ListTroubleshootScriptsResponse,
  PreflightLabServerLifecycleResponse,
  PreflightLabServerReleaseResponse,
  ReleaseLabServerRequest,
  ReleaseLabServerResponse,
  RestartLabServerResponse,
  RunTroubleshootScriptResponse,
  StartLabServerResponse,
  StopLabServerResponse,
  UpdatePassThroughFlagsResponse,
} from '../../models/host_action';
import {
  CheckRemoteControlEligibilityResponse,
  DeviceTarget,
  GetHostDeviceSummariesResponse,
  HostOverviewPageData,
  ReinitializeDevicesResponse,
  RemoteControlDevicesRequest,
  RemoteControlDevicesResponse,
} from '../../models/host_overview';

import {HostService} from './host_service';

/** An implementation of the HostService that uses HTTP to fetch data. */
@Injectable()
export class HttpHostService extends HostService {
  private readonly appData: AppData = inject(APP_DATA);
  private readonly apiUrl = `${this.appData.labConsoleServerUrl}/v6/hosts`;
  private readonly http = inject(HttpClient);

  constructor() {
    super();
  }

  override getHostHeaderInfo(hostName: string): Observable<HostHeaderInfo> {
    return this.http.get<HostHeaderInfo>(
      `${this.apiUrl}/${hostName}/header-info`,
    );
  }

  override getHostOverview(hostName: string): Observable<HostOverviewPageData> {
    return this.http.get<HostOverviewPageData>(
      `${this.apiUrl}/${hostName}/overview`,
    );
  }

  override getHostDeviceSummaries(
    hostName: string,
  ): Observable<GetHostDeviceSummariesResponse> {
    return this.http.get<GetHostDeviceSummariesResponse>(
      `${this.apiUrl}/${hostName}/devices`,
    );
  }

  override getHostDebugInfo(
    hostName: string,
  ): Observable<GetHostDebugInfoResponse> {
    return this.http.get<GetHostDebugInfoResponse>(
      `${this.apiUrl}/${hostName}/debug-info`,
    );
  }

  override getPopularFlags(
    hostName: string,
  ): Observable<GetPopularFlagsResponse> {
    return this.http.get<GetPopularFlagsResponse>(
      `${this.apiUrl}/${hostName}/popular-flags`,
    );
  }

  override updatePassThroughFlags(
    hostName: string,
    flags: string,
  ): Observable<UpdatePassThroughFlagsResponse> {
    return this.http.post<UpdatePassThroughFlagsResponse>(
      `${this.apiUrl}/${hostName}/updatePassThroughFlags`,
      {
        'flags': flags,
      },
    );
  }

  override preflightLabServerRelease(
    hostName: string,
  ): Observable<PreflightLabServerReleaseResponse> {
    return this.http.get<PreflightLabServerReleaseResponse>(
      `${this.apiUrl}/${hostName}/preflightLabServerRelease`,
    );
  }

  override preflightLabServerLifecycle(
    hostName: string,
    action: LifecycleActionType,
  ): Observable<PreflightLabServerLifecycleResponse> {
    return this.http.post<PreflightLabServerLifecycleResponse>(
      `${this.apiUrl}/${hostName}:preflightLifecycle`,
      {
        action,
      },
    );
  }

  override decommissionMissingDevices(
    hostName: string,
    deviceIds: string[],
  ): Observable<void> {
    return this.http.post<void>(
      `${this.apiUrl}/${hostName}/decommissionMissingDevices`,
      {
        'deviceIds': deviceIds,
      },
    );
  }

  override checkRemoteControlEligibility(
    hostName: string,
    targets: DeviceTarget[],
  ): Observable<CheckRemoteControlEligibilityResponse> {
    return this.http
      .post<CheckRemoteControlEligibilityResponse>(
        `${this.apiUrl}/${hostName}/checkRemoteControlEligibility`,
        {
          'targets': targets, // TODO: Find a way to make the API work well without renaming the params.
          'allowPartialEligibility': true,
        },
      )
      .pipe(
        map((response) => {
          // The backend omits empty repeated fields. A backend released
          // before the Run as options sends none of them either.
          response.results = response.results ?? [];
          for (const res of response.results) {
            res.supportedProxyTypes ??= [];
            res.runAsOptions ??= [];
            res.subDeviceResults ??= [];
          }

          if (response.sessionOptions) {
            response.sessionOptions.commonProxyTypes ??= [];
            response.sessionOptions.commonRunAsOptions ??= [];
          }
          return response;
        }),
      );
  }

  override remoteControlDevices(
    hostName: string,
    req: RemoteControlDevicesRequest,
  ): Observable<RemoteControlDevicesResponse> {
    return this.http.post<RemoteControlDevicesResponse>(
      `${this.apiUrl}/${hostName}/remoteControlDevices`,
      req,
    );
  }

  override decommissionHost(
    hostName: string,
  ): Observable<DecommissionHostResponse> {
    return this.http.post<DecommissionHostResponse>(
      `${this.apiUrl}/${hostName}:decommission`,
      {},
    );
  }

  override releaseLabServer(
    hostName: string,
    req: ReleaseLabServerRequest,
  ): Observable<ReleaseLabServerResponse> {
    return this.http.post<ReleaseLabServerResponse>(
      `${this.apiUrl}/${hostName}:deploy`,
      req,
    );
  }

  override startLabServer(
    hostName: string,
  ): Observable<StartLabServerResponse> {
    return this.http.post<StartLabServerResponse>(
      `${this.apiUrl}/${hostName}:start`,
      {},
    );
  }

  override restartLabServer(
    hostName: string,
  ): Observable<RestartLabServerResponse> {
    return this.http.post<RestartLabServerResponse>(
      `${this.apiUrl}/${hostName}:restart`,
      {},
    );
  }

  override stopLabServer(hostName: string): Observable<StopLabServerResponse> {
    return this.http.post<StopLabServerResponse>(
      `${this.apiUrl}/${hostName}:stop`,
      {},
    );
  }

  override runTroubleshootScript(
    hostName: string,
    script: string,
    universe: string,
  ): Observable<RunTroubleshootScriptResponse> {
    return this.http.post<RunTroubleshootScriptResponse>(
      `${this.apiUrl}/${hostName}/runTroubleshootScript`,
      {
        hostName,
        script,
        universe,
      },
    );
  }

  override listTroubleshootScripts(
    hostName: string,
    universe: string,
  ): Observable<ListTroubleshootScriptsResponse> {
    return this.http.post<ListTroubleshootScriptsResponse>(
      `${this.apiUrl}/${hostName}/listTroubleshootScripts`,
      {
        hostName,
        universe,
      },
    );
  }

  override reinitializeDevices(
    hostName: string,
    deviceIds: readonly string[],
  ): Observable<ReinitializeDevicesResponse> {
    return this.http.post<ReinitializeDevicesResponse>(
      `${this.apiUrl}/${encodeURIComponent(hostName)}/reinitializeDevices`,
      {
        'deviceIds': deviceIds,
      },
    );
  }
}
