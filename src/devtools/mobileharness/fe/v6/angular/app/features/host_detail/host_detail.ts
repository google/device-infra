import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
} from '@angular/core';
import {rxResource, toSignal} from '@angular/core/rxjs-interop';
import {MatIconModule} from '@angular/material/icon';
import {MatSnackBarRef} from '@angular/material/snack-bar';
import {ActivatedRoute} from '@angular/router';
import {
  defer,
  Observable,
  of,
  ReplaySubject,
  Subject,
  Subscription,
} from 'rxjs';
import {
  catchError,
  map,
  startWith,
  switchMap,
  throttleTime,
} from 'rxjs/operators';

import {APP_DATA, getLegacyFeUrl} from '../../core/models/app_data';
import {
  GetHostDeviceSummariesResponse,
  HostOverviewPageData,
} from '../../core/models/host_overview';
import {HOST_SERVICE} from '../../core/services/host/host_service';
import {LegacyConsoleBanner} from '../../shared/components/legacy_console_banner/legacy_console_banner';
import {NavLink} from '../../shared/components/nav_link/nav_link';
import {OpenInNewTabButton} from '../../shared/components/open_in_new_tab_button/open_in_new_tab_button';
import {useCopyToClipboard} from '../../shared/composables/copy';
import {usePageTitle} from '../../shared/composables/page_title';
import {LoadingService} from '../../shared/services/loading_service';
import {SnackBarService} from '../../shared/services/snackbar_service';
import {getErrorMessage} from '../../shared/utils/error_utils';
import {HostActionBar} from './components/host_action_bar/host_action_bar';
import {HostOverviewPage} from './components/host_overview/host_overview';

interface HostLoadRequest {
  hostName: string | null;
  isRefresh: boolean;
}

interface HostPageData {
  hostOverviewPageData: HostOverviewPageData | null;
  deviceSummaries$?: Observable<GetHostDeviceSummariesResponse>;
  error?: string;
  hostName: string | null;
}

/**
 * Component for displaying the detail of a host.
 */
@Component({
  selector: 'app-host-detail',
  templateUrl: './host_detail.ng.html',
  styleUrl: './host_detail.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatIconModule,
    HostOverviewPage,
    HostActionBar,
    LegacyConsoleBanner,
    NavLink,
    OpenInNewTabButton,
  ],
  host: {
    '[class.has-background]': 'hasBackground()',
  },
})
export class HostDetail {
  private readonly destroyRef = inject(DestroyRef);
  private readonly route = inject(ActivatedRoute);
  private readonly hostService = inject(HOST_SERVICE);
  protected readonly loadingService = inject(LoadingService);
  private readonly snackBar = inject(SnackBarService);
  private readonly appData = inject(APP_DATA);

  readonly legacyFeUrl = getLegacyFeUrl(this.appData.applicationId ?? '');
  readonly copyToClipboard = useCopyToClipboard();

  private readonly hostName$ = this.route.paramMap.pipe(
    map((params) => params.get('hostName')),
  );
  private readonly hostName = toSignal(this.hostName$);

  readonly hasBackground = toSignal(
    this.route.queryParamMap.pipe(
      map((params) => params.get('is_embedded_mode') !== 'true'),
    ),
    {initialValue: true},
  );

  private readonly pageTitle = computed(() =>
    this.hasBackground() && this.hostName() ? `Host ${this.hostName()}` : null,
  );

  private readonly refresh$ = new Subject<void>();

  /**
   * The host to load: once for each host name of the route, and again for each
   * refresh of that host, at most once per second.
   */
  private readonly loadRequest = toSignal(
    this.hostName$.pipe(
      switchMap((hostName) =>
        this.refresh$.pipe(
          map((): HostLoadRequest => ({hostName, isRefresh: true})),
          startWith<HostLoadRequest>({hostName, isRefresh: false}),
        ),
      ),
      throttleTime(1000, undefined, {leading: true, trailing: true}),
    ),
  );

  private refreshSnackBarRef?: MatSnackBarRef<unknown>;
  private activeDeviceFetch?: {hostName: string; sub: Subscription};

  private readonly hostResource = rxResource<
    HostPageData,
    HostLoadRequest | undefined
  >({
    params: () => this.loadRequest(),
    stream: ({params}) => this.fetchHostPageData(params),
  });

  readonly hostPageData = linkedSignal<
    HostPageData | undefined,
    HostPageData | null
  >({
    source: () => this.hostResource.value(),
    computation: (curr, previous) => {
      const prev = previous?.value ?? null;
      if (!curr) {
        return prev;
      }
      if (curr.hostOverviewPageData) {
        return curr;
      }
      // Keep showing the last successful data on a failed refresh of the same
      // host while the error snackbar informs the user.
      if (prev?.hostOverviewPageData && prev.hostName === curr.hostName) {
        return prev;
      }
      return curr;
    },
  }).asReadonly();

  constructor() {
    usePageTitle(this.pageTitle);
    this.destroyRef.onDestroy(() => {
      this.activeDeviceFetch?.sub.unsubscribe();
      this.dismissRefreshSnackBar();
      this.loadingService.hide();
    });
  }

  /**
   * Triggers a refresh of the host data.
   */
  triggerRefresh(): void {
    this.refresh$.next();
  }

  private dismissRefreshSnackBar(): void {
    this.refreshSnackBarRef?.dismiss();
    this.refreshSnackBarRef = undefined;
  }

  private fetchHostPageData({
    hostName,
    isRefresh,
  }: HostLoadRequest): Observable<HostPageData> {
    if (
      this.activeDeviceFetch &&
      this.activeDeviceFetch.hostName !== hostName
    ) {
      this.activeDeviceFetch.sub.unsubscribe();
    }

    if (!hostName) {
      this.dismissRefreshSnackBar();
      this.loadingService.hide();
      return of<HostPageData>({
        hostOverviewPageData: null,
        error: 'No host name provided in the route.',
        hostName: null,
      });
    }

    this.dismissRefreshSnackBar();
    if (isRefresh) {
      this.refreshSnackBarRef = this.snackBar.showInProgress(
        'Refreshing host data...',
      );
    }
    this.loadingService.show();

    return new Observable<HostPageData>((subscriber) => {
      const deviceSummariesSubject =
        new ReplaySubject<GetHostDeviceSummariesResponse>(1);
      const deviceSummaries$ = deviceSummariesSubject.asObservable();
      let handedOff = false;

      const deviceSub = defer(() =>
        this.hostService.getHostDeviceSummaries(hostName),
      ).subscribe(deviceSummariesSubject);

      const overviewSub = defer(() =>
        this.hostService.getHostOverview(hostName),
      )
        .pipe(
          map((hostOverviewPageData) => {
            this.loadingService.hide();
            this.activeDeviceFetch?.sub.unsubscribe();
            this.activeDeviceFetch = {hostName, sub: deviceSub};
            handedOff = true;
            if (isRefresh) {
              this.dismissRefreshSnackBar();
              this.snackBar.showSuccess('Host data refreshed.');
            }
            return {
              hostOverviewPageData,
              deviceSummaries$,
              error: undefined,
              hostName,
            };
          }),
          catchError((err) => {
            console.error(`Error fetching host ${hostName}:`, err);
            this.loadingService.hide();
            if (isRefresh) {
              this.dismissRefreshSnackBar();
              this.snackBar.showError(
                `Failed to refresh host data for host: ${hostName}.`,
              );
            }
            return of<HostPageData>({
              hostOverviewPageData: null,
              error: `Failed to load host data for host: ${hostName}. ${getErrorMessage(err)}`,
              hostName,
            });
          }),
        )
        .subscribe(subscriber);

      return () => {
        overviewSub.unsubscribe();
        if (!handedOff) {
          deviceSub.unsubscribe();
        }
      };
    });
  }
}
