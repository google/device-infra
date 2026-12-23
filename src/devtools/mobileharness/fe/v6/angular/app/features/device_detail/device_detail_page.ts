import {CommonModule} from '@angular/common';
import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  computed,
  inject,
  OnDestroy,
  OnInit,
  signal,
  ViewChild,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatMenuModule} from '@angular/material/menu';
import {MatSnackBarRef} from '@angular/material/snack-bar';
import {MatTooltipModule} from '@angular/material/tooltip';
import {Title} from '@angular/platform-browser';
import {ActivatedRoute, Router, RouterModule} from '@angular/router';
import {LoadingService} from '@deviceinfra/app/shared/services/loading_service';
import {
  combineLatest,
  merge,
  Observable,
  of,
  ReplaySubject,
  Subject,
} from 'rxjs';
import {
  catchError,
  distinctUntilChanged,
  map,
  scan,
  shareReplay,
  switchMap,
  takeUntil,
  tap,
  throttleTime,
} from 'rxjs/operators';

import {dateUtils} from '@deviceinfra/app/shared/utils/date_utils';
import {APP_DATA, getLegacyFeUrl} from '../../core/models/app_data';
import {DeviceOverviewPageData} from '../../core/models/device_overview';
import {DEVICE_SERVICE} from '../../core/services/device/device_service';
import {
  EnvUniverseService,
  UNIVERSE_GOOGLE_1P,
} from '../../core/services/env_universe_service';
import {LegacyConsoleBanner} from '../../shared/components/legacy_console_banner/legacy_console_banner';
import {NavLink} from '../../shared/components/nav_link/nav_link';
import {OpenInNewTabButton} from '../../shared/components/open_in_new_tab_button/open_in_new_tab_button';
import {formatPageTitle} from '../../shared/composables/page_title';
import {ClipboardService} from '../../shared/services/clipboard_service';
import {SnackBarService} from '../../shared/services/snackbar_service';
import {getErrorMessage} from '../../shared/utils/error_utils';
import {DeviceActionBar} from './components/device_action_bar/device_action_bar';
import {DeviceOverviewTab} from './components/device_overview_tab/device_overview_tab';
import {HealthStatisticTab} from './components/health_statistic_tab/health_statistic_tab';
import {TestHistoryTab} from './components/test_history_tab/test_history_tab';

declare interface DevicePageData {
  pageData: DeviceOverviewPageData | null;
  error?: string | null;
  id?: string | null;
  universe?: string | null;
}

type DeviceDetailTab = 'overview' | 'test-history' | 'health' | 'record';

function parseDeviceDetailTab(
  value: string | null | undefined,
): DeviceDetailTab | null {
  if (value === 'overview' || value === 'test-history' || value === 'health') {
    return value;
  }
  return null;
}

/**
 * Component for displaying the detailed information of a single device.
 * It fetches device data based on the ID from the route parameters and
 * presents different tabs for overview, test history, health, and records.
 */
@Component({
  selector: 'app-device-detail-page',
  standalone: true,
  imports: [
    CommonModule,
    RouterModule,
    MatIconModule,
    MatMenuModule,
    DeviceOverviewTab,
    DeviceActionBar,
    HealthStatisticTab,
    TestHistoryTab,
    MatTooltipModule,
    NavLink,
    LegacyConsoleBanner,
    OpenInNewTabButton,
  ],
  templateUrl: './device_detail_page.ng.html',
  styleUrl: './device_detail_page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[class.has-background]': 'hasBackground',
  },
})
export class DeviceDetailPage implements OnInit, OnDestroy {
  hasBackground = true;

  @ViewChild(DeviceActionBar) actionBar!: DeviceActionBar;
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly deviceService = inject(DEVICE_SERVICE);
  private readonly snackBar = inject(SnackBarService);
  private readonly titleService = inject(Title);
  private readonly destroyed = new ReplaySubject<void>(1);
  private readonly appData = inject(APP_DATA);
  private readonly clipboardService = inject(ClipboardService);
  protected readonly loadingService = inject(LoadingService);
  private readonly envUniverseService = inject(EnvUniverseService);

  readonly legacyFeUrl = getLegacyFeUrl(this.appData.applicationId ?? '');

  /**
   * Subject to trigger a refresh of the overview/main page data.
   */
  private readonly overviewRefresh$ = new Subject<void>();
  /** Subject to load the overview/main page data again, without notice. */
  private readonly overviewReload$ = new Subject<void>();
  private refreshSnackBarRef?: MatSnackBarRef<unknown>;

  /** Subject to trigger a refresh of the Test History tab data. */
  readonly testHistoryRefresh$ = new Subject<void>();
  /** Subject to trigger a refresh of the Health Statistics tab data. */
  readonly healthRefresh$ = new Subject<void>();

  /**
   * Triggers a refresh of the device data, refreshing the active tab (e.g., test history
   * or health statistics) and always refreshing the overview/device status.
   */
  triggerRefresh(): void {
    if (this.activeTab() === 'test-history') {
      this.testHistoryRefresh$.next();
    } else if (this.activeTab() === 'health') {
      this.healthRefresh$.next();
    }
    // Always refresh the overview tab, so that the device status is up to date.
    this.overviewRefresh$.next();
  }

  /**
   * Loads the device again after an action changed it. Unlike a refresh that
   * the user asks for, it shows no messages of its own: the action tells the
   * user what happened.
   */
  reloadDevice(): void {
    this.overviewReload$.next();
  }

  activeTab = signal<DeviceDetailTab>('overview');
  private rawTabParam: string | null = null;
  // Latches true the first time the Test History tab is opened. The tab is then
  // kept mounted (hidden when inactive) so switching away and back does not
  // recreate the component and refetch its data.
  readonly testHistoryVisited = signal(false);
  readonly isGoogleInternal = this.envUniverseService.isGoogleInternal();
  private readonly routeUniverse = signal<string | null>(
    this.route.snapshot?.queryParamMap?.get('universe') ?? null,
  );
  readonly isGoogle1p = computed(() => {
    if (!this.isGoogleInternal) {
      return false;
    }
    const universe = this.routeUniverse();
    return universe
      ? universe === UNIVERSE_GOOGLE_1P
      : this.envUniverseService.isGoogle1P();
  });

  ngOnInit() {
    this.route.queryParamMap
      .pipe(
        map((params) => ({
          rawTab: params.get('tab'),
          universe: params.get('universe'),
        })),
        distinctUntilChanged(
          (prev, curr) =>
            prev.rawTab === curr.rawTab && prev.universe === curr.universe,
        ),
        takeUntil(this.destroyed),
      )
      .subscribe(({rawTab, universe}) => {
        this.routeUniverse.set(universe);
        this.rawTabParam = rawTab;
        const parsedTab = parseDeviceDetailTab(rawTab);
        const isTabAvailable =
          parsedTab === 'overview' ||
          (parsedTab === 'test-history' && this.isGoogleInternal) ||
          (parsedTab === 'health' && this.isGoogle1p());
        const tab = parsedTab && isTabAvailable ? parsedTab : 'overview';
        this.setActiveTab(tab, Boolean(rawTab) && tab === 'overview');
      });

    combineLatest([
      this.route.paramMap.pipe(
        map((params) => params.get('id')),
        distinctUntilChanged(),
      ),
      this.route.queryParamMap.pipe(
        map((params) => params.get('is_embedded_mode') === 'true'),
        distinctUntilChanged(),
      ),
    ])
      .pipe(takeUntil(this.destroyed))
      .subscribe(([id, isEmbedded]: [string | null, boolean]) => {
        const isStandalone = !isEmbedded;
        this.hasBackground = isStandalone;
        this.cdr.markForCheck();
        // for embedded mode, we don't need to set the title.
        if (isStandalone && id) {
          this.titleService.setTitle(formatPageTitle(`Device ${id}`));
        } else {
          this.titleService.setTitle(formatPageTitle());
        }
      });
  }

  /**
   * Cleans up subscriptions, dismisses snackbars, and completes all refresh subjects.
   */
  ngOnDestroy(): void {
    this.refreshSnackBarRef?.dismiss();
    this.refreshSnackBarRef = undefined;
    this.loadingService.hide();
    this.overviewRefresh$.complete();
    this.overviewReload$.complete();
    this.testHistoryRefresh$.complete();
    this.healthRefresh$.complete();
    this.destroyed.next();
    this.destroyed.complete();
    this.titleService.setTitle(formatPageTitle());
  }

  readonly devicePageData$: Observable<DevicePageData> = combineLatest([
    this.route.paramMap.pipe(
      map((params) => params.get('id')),
      distinctUntilChanged(),
    ),
    this.route.queryParamMap.pipe(
      map((params) => ({
        hostName: params.get('host_name'),
        universe: params.get('universe'),
      })),
      distinctUntilChanged(
        (prev, curr) =>
          prev.hostName === curr.hostName && prev.universe === curr.universe,
      ),
    ),
  ]).pipe(
    switchMap(
      /**
       * Maps the route parameters to a stream of objects containing the device ID,
       * host name, universe, and a flag indicating if it's a refresh operation.
       *
       * @param param0 A tuple containing the device ID and the optional host name and universe from the URL.
       * @return An Observable emitting an object with id, hostName, universe, and isRefresh.
       */
      ([id, {hostName, universe}]) =>
        merge(
          of({id, hostName, universe, isRefresh: false}),
          this.overviewRefresh$.pipe(
            map(() => ({id, hostName, universe, isRefresh: true})),
          ),
          this.overviewReload$.pipe(
            map(() => ({id, hostName, universe, isRefresh: false})),
          ),
        ),
    ),
    throttleTime(1000, undefined, {leading: true, trailing: true}),
    tap(({isRefresh}) => {
      if (isRefresh) {
        this.refreshSnackBarRef?.dismiss();
        this.refreshSnackBarRef = this.snackBar.showInProgress(
          'Refreshing device data...',
        );
      }
    }),
    tap(() => {
      this.loadingService.show();
    }),
    switchMap(
      /**
       * Fetches the device overview data based on the route parameters and refresh state.
       *
       * @param param0 An object containing the device ID, optional host name, optional universe, and a flag indicating if this is a refresh operation.
       * @return An Observable emitting the DevicePageData.
       */
      ({id, hostName, universe, isRefresh}) => {
        if (!id) {
          this.loadingService.hide();
          return of<DevicePageData>({
            pageData: null,
            error: 'No device ID provided in the route.',
            id: null,
            universe,
          });
        }

        return this.deviceService
          .getDeviceOverview({
            id,
            forceRefresh: true,
            hostName: hostName || undefined,
          })
          .pipe(
            map((pageData) => {
              this.loadingService.hide();
              if (isRefresh && this.refreshSnackBarRef) {
                this.refreshSnackBarRef.dismiss();
                this.refreshSnackBarRef = undefined;
                this.snackBar.showSuccess('Device data refreshed.');
              }
              return {
                pageData,
                error: undefined,
                id,
                universe,
              };
            }),
            catchError((err) => {
              console.error(`Error fetching device ${id}:`, err);
              this.loadingService.hide();
              if (this.refreshSnackBarRef) {
                this.refreshSnackBarRef.dismiss();
                this.refreshSnackBarRef = undefined;
                this.snackBar.showError(
                  `Failed to refresh device data for device: ${id}.`,
                );
              }
              return of<DevicePageData>({
                pageData: null,
                error: `Failed to load device data for device: ${id}. ${getErrorMessage(err)}`,
                id,
                universe,
              });
            }),
          );
      },
    ),
    scan<DevicePageData, DevicePageData>(
      (acc, curr) => {
        if (curr.pageData) {
          return curr;
        }
        // If failure, check if ID and universe match previous success
        if (
          acc.pageData &&
          acc.id === curr.id &&
          acc.universe === curr.universe
        ) {
          return {
            ...acc,
            error: undefined, // Clear error for silent failure
          };
        }
        return curr;
      },
      {pageData: null, id: null, universe: null},
    ),
    shareReplay(1),
  );

  setActiveTab(tab: DeviceDetailTab, syncUrl = true): void {
    if (tab === 'test-history') {
      this.testHistoryVisited.set(true);
    }
    this.activeTab.set(tab);
    const targetParam = tab === 'overview' ? null : tab;
    if (syncUrl && this.rawTabParam !== targetParam) {
      this.rawTabParam = targetParam;
      void this.router.navigate([], {
        relativeTo: this.route,
        queryParams: {tab: targetParam},
        queryParamsHandling: 'merge',
        replaceUrl: true,
      });
    }
  }

  unquarantineDevice() {
    if (this.actionBar.getAction('quarantine')?.isReady) {
      this.actionBar.onQuarantine();
    } else {
      this.actionBar.showComingSoonPopup('quarantine');
    }
  }

  changeQuarantine() {
    if (this.actionBar.getAction('quarantine')?.isReady) {
      this.actionBar.onChangeQuarantine();
    } else {
      this.actionBar.showComingSoonPopup('quarantine');
    }
  }

  formatRemainingTime(expiry: string | undefined): string {
    if (!expiry) return '';
    const diffMs = new Date(expiry).getTime() - new Date().getTime();
    if (diffMs <= 0) return ' (Expired)';

    const diffSeconds = Math.floor(diffMs / 1000);
    const diffMinutes = Math.floor(diffSeconds / 60);
    const diffHours = Math.floor(diffMinutes / 60);
    const diffDays = Math.floor(diffHours / 24);

    if (diffDays > 0) {
      return ` (${diffDays} day${diffDays > 1 ? 's' : ''} left)`;
    } else if (diffHours > 0) {
      return ` (${diffHours} hour${diffHours > 1 ? 's' : ''} left)`;
    } else if (diffMinutes > 0) {
      return ` (${diffMinutes} minute${diffMinutes > 1 ? 's' : ''} left)`;
    } else {
      return ` (less than 1 minute left)`;
    }
  }

  copyToClipboard(text: string): void {
    const success = this.clipboardService.copyToClipboard(text);
    if (success) {
      this.snackBar.showSuccess('Copied to clipboard!');
    } else {
      this.snackBar.showError('Failed to copy text.');
    }
  }

  getFormattedQuarantineExpiry(expiry: string): string {
    return dateUtils.format(expiry);
  }
}
