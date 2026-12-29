import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {
  ComponentFixture,
  DeferBlockBehavior,
  DeferBlockState,
  TestBed,
} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {MatTooltipModule} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {
  ActivatedRoute,
  convertToParamMap,
  Params,
  provideRouter,
  Router,
} from '@angular/router';
import {APP_DATA} from '@deviceinfra/app/core/models/app_data';
import {of, Subject} from 'rxjs';
import {ActionBarAction} from '../../../../core/constants/action_bar_config';
import {
  HostOverview,
  HostOverviewPageData,
} from '../../../../core/models/host_overview';
import {EnvUniverseService} from '../../../../core/services/env_universe_service';
import {Environment} from '../../../../core/services/environment';
import {FeatureEnablementService} from '../../../../core/services/feature_enablement_service';
import {ComingSoonService} from '../../../../shared/services/coming_soon_service';
import {SnackBarService} from '../../../../shared/services/snackbar_service';
import {HostAdvancedOpsDialog} from '../host_advanced_ops_dialog/host_advanced_ops_dialog';
import {HostConfig} from '../host_config/host_config';
import {HostConfigV2Dialog} from '../host_config/host_config_v2/host_config_v2_dialog';
import {
  HostConfigV2DialogResult,
  HostConfigV2SectionId,
} from '../host_config/host_config_v2/host_config_v2_models';
import {HostEmpty} from '../host_config/host_empty/host_empty';
import {HostSettings} from '../host_config/host_settings/host_settings';
import {HostWizard} from '../host_config/host_wizard/host_wizard';
import {HostDebugDialog} from '../host_debug_dialog/host_debug_dialog';
import {HostDecommissionDialog} from '../host_decommission_dialog/host_decommission_dialog';
import {HostWifiDialog} from '../host_wifi_dialog/host_wifi_dialog';
import {HostActionBar} from './host_action_bar';

@Component({
  standalone: true,
  imports: [HostActionBar],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      style="container: detail-sheet / inline-size;"
      [style.width.px]="containerWidth()"
    >
      <app-host-action-bar [pageData]="pageData()"></app-host-action-bar>
    </div>
  `,
})
class HostActionBarContainerHostComponent {
  readonly containerWidth = signal(600);
  readonly pageData = signal<HostOverviewPageData>({} as HostOverviewPageData);
}

describe('HostActionBar', () => {
  let component: HostActionBar;
  let fixture: ComponentFixture<HostActionBar>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let comingSoonService: jasmine.SpyObj<ComingSoonService>;

  const mockPageData: HostOverviewPageData = {
    headerInfo: {
      hostName: 'test-host',
      actions: {
        configuration: {
          enabled: true,
          visible: true,
          tooltip: 'Config tooltip',
          isReady: false,
        },
        debug: {
          enabled: true,
          visible: true,
          tooltip: 'Debug tooltip',
          isReady: true,
        },
        decommission: {
          enabled: true,
          visible: true,
          tooltip: 'Remove the missing host',
          isReady: true,
        },
        advancedOperations: {
          enabled: true,
          visible: true,
          tooltip: 'Advanced operations tooltip',
          isReady: true,
        },
      },
    },
    overviewContent: {
      hostName: 'test-host',
      ip: '127.0.0.1',
    } as HostOverview,
  };

  let mockEnvironment: jasmine.SpyObj<Environment>;
  let featureEnablementService: jasmine.SpyObj<FeatureEnablementService>;

  beforeEach(async () => {
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    comingSoonService = jasmine.createSpyObj('ComingSoonService', [
      'show',
      'showForDevice',
      'showForHost',
    ]);

    mockEnvironment = jasmine.createSpyObj('Environment', ['isGoogleInternal']);
    mockEnvironment.isGoogleInternal.and.returnValue(true);
    featureEnablementService = jasmine.createSpyObj(
      'FeatureEnablementService',
      [
        'isHostConfigEnabled',
        'isHostWifiConfigEnabled',
        'isInternalConfigV2Enabled',
      ],
    );
    featureEnablementService.isHostConfigEnabled.and.returnValue(true);
    featureEnablementService.isHostWifiConfigEnabled.and.returnValue(false);
    featureEnablementService.isInternalConfigV2Enabled.and.returnValue(false);

    await TestBed.configureTestingModule({
      deferBlockBehavior: DeferBlockBehavior.Manual,
      imports: [HostActionBar, MatTooltipModule, NoopAnimationsModule],
      providers: [
        {provide: MatDialog, useValue: dialog},
        {provide: ComingSoonService, useValue: comingSoonService},
        {provide: APP_DATA, useValue: {applicationId: 'test-app'}},
        {provide: Environment, useValue: mockEnvironment},
        {
          provide: FeatureEnablementService,
          useValue: featureEnablementService,
        },
        {
          provide: ActivatedRoute,
          useValue: {
            queryParams: of({}),
          },
        },
        provideRouter([]),
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(HostActionBar);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('pageData', mockPageData);
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('should show visible actions', () => {
    const configButton = fixture.debugElement.query(
      By.css('[data-testid="configuration-button-2xl"]'),
    );
    const debugButton = fixture.debugElement.query(
      By.css('[data-testid="debug-button-2xl"]'),
    );
    const decommissionButton = fixture.debugElement.query(
      By.css('[data-testid="decommission-button-2xl"]'),
    );

    expect(configButton).toBeTruthy();
    expect(debugButton).toBeTruthy();
    expect(decommissionButton).toBeTruthy();
    expect(decommissionButton.nativeElement.textContent).toContain('Remove');
    expect(decommissionButton.nativeElement.textContent).not.toContain(
      'Decommission',
    );
  });

  it('should open debug dialog on action click', () => {
    const debugButton = fixture.debugElement.query(
      By.css('[data-testid="debug-button-2xl"]'),
    );
    debugButton.nativeElement.click();
    expect(dialog.open).toHaveBeenCalledWith(
      HostDebugDialog,
      jasmine.objectContaining({
        data: {hostName: 'test-host'},
      }),
    );
  });

  it('should open advanced operations dialog on action click', () => {
    const advancedOpsButton = fixture.debugElement.query(
      By.css('[data-testid="advancedOperations-button-2xl"]'),
    );
    advancedOpsButton.nativeElement.click();
    expect(dialog.open).toHaveBeenCalledWith(
      HostAdvancedOpsDialog,
      jasmine.objectContaining({
        data: {hostName: 'test-host'},
      }),
    );
  });

  it('should open decommission dialog on action click', () => {
    const decommissionButton = fixture.debugElement.query(
      By.css('[data-testid="decommission-button-2xl"]'),
    );
    decommissionButton.nativeElement.click();
    expect(dialog.open).toHaveBeenCalledWith(
      HostDecommissionDialog,
      jasmine.objectContaining({
        data: {hostName: 'test-host'},
      }),
    );
  });

  it('should trigger Coming Soon service when clicking a not-ready action', () => {
    const configButton = fixture.debugElement.query(
      By.css('[data-testid="configuration-button-2xl"]'),
    );
    configButton.nativeElement.click();
    expect(comingSoonService.showForHost).toHaveBeenCalledWith(
      ActionBarAction.HOST_CONFIGURATION,
      component.legacyFeUrl,
      component.pageData().headerInfo.hostName,
      component.pageData().overviewContent.ip,
    );
  });

  it('should open HostConfig dialog on openConfiguration, handle reset and call HostEmpty and HostWizard', () => {
    mockEnvironment.isGoogleInternal.and.returnValue(true);
    const configDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);
    const emptyDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);
    const wizardDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);

    configDialogRefSpy.afterClosed.and.returnValue(
      of({action: 'reset', hostName: 'test-host'}),
    );
    emptyDialogRefSpy.afterClosed.and.returnValue(
      of({action: 'new', hostName: 'test-host', config: null}),
    );

    dialog.open.and.callFake((component: unknown) => {
      if (component === HostConfig) {
        return configDialogRefSpy;
      }
      if (component === HostEmpty) {
        return emptyDialogRefSpy;
      }
      return wizardDialogRefSpy;
    });

    component.onConfiguration();

    expect(dialog.open).toHaveBeenCalledWith(HostConfig, jasmine.any(Object));
    expect(dialog.open).toHaveBeenCalledWith(HostEmpty, jasmine.any(Object));
    expect(dialog.open).toHaveBeenCalledWith(HostWizard, jasmine.any(Object));
  });

  it('should open HostSettings dialog if non-internal, and call HostEmpty on reset result', () => {
    mockEnvironment.isGoogleInternal.and.returnValue(false);
    const configDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);
    const settingsDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);
    const emptyDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);

    configDialogRefSpy.afterClosed.and.returnValue(
      of({action: 'new', hostName: 'test-host', config: null}),
    );
    settingsDialogRefSpy.afterClosed.and.returnValue(
      of({action: 'reset', hostName: 'test-host'}),
    );
    emptyDialogRefSpy.afterClosed.and.returnValue(of(undefined));

    dialog.open.and.callFake((component: unknown) => {
      if (component === HostConfig) {
        return configDialogRefSpy;
      }
      if (component === HostSettings) {
        return settingsDialogRefSpy;
      }
      return emptyDialogRefSpy;
    });

    component.onConfiguration();

    expect(dialog.open).toHaveBeenCalledWith(HostConfig, jasmine.any(Object));
    expect(dialog.open).toHaveBeenCalledWith(HostSettings, jasmine.any(Object));
    expect(dialog.open).toHaveBeenCalledWith(HostEmpty, jasmine.any(Object));
  });

  it('should open HostWizard dialog but not HostSettings for copy action if non-internal', () => {
    mockEnvironment.isGoogleInternal.and.returnValue(false);
    const configDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);
    const wizardDialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
      'afterClosed',
    ]);

    configDialogRefSpy.afterClosed.and.returnValue(
      of({action: 'copy', hostName: 'test-host', config: null}),
    );

    dialog.open.and.callFake((component: unknown) => {
      if (component === HostConfig) {
        return configDialogRefSpy;
      }
      return wizardDialogRefSpy;
    });

    component.onConfiguration();

    expect(dialog.open).toHaveBeenCalledWith(HostConfig, jasmine.any(Object));
    expect(dialog.open).toHaveBeenCalledWith(HostWizard, jasmine.any(Object));
    expect(dialog.open).not.toHaveBeenCalledWith(
      HostSettings,
      jasmine.any(Object),
    );
  });

  it('getAction should return correct action state', () => {
    expect(component.getAction('configuration')).toEqual({
      enabled: true,
      visible: true,
      tooltip: 'Config tooltip',
      isReady: false,
    });

    expect(component.getAction('debug')).toEqual({
      enabled: true,
      visible: true,
      tooltip: 'Debug tooltip',
      isReady: true,
    });

    expect(component.getAction('advancedOperations')).toEqual({
      enabled: true,
      visible: true,
      tooltip: 'Advanced operations tooltip',
      isReady: true,
    });
  });

  describe('when the host Wi-Fi configuration is enabled (ATS)', () => {
    let snackBar: SnackBarService;

    /** Makes the Configure Wi-Fi dialog close with the given result. */
    function closeWifiDialogWith(result: unknown): void {
      const dialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
      dialogRef.afterClosed.and.returnValue(of(result));
      dialog.open.and.returnValue(dialogRef);
    }

    beforeEach(() => {
      featureEnablementService.isHostWifiConfigEnabled.and.returnValue(true);
      snackBar = TestBed.inject(SnackBarService);
      spyOn(snackBar, 'showSuccess');
    });

    it('opens the Configure Wi-Fi dialog of the host instead of the host configuration', () => {
      closeWifiDialogWith(undefined);

      component.onConfiguration();

      expect(dialog.open).toHaveBeenCalledOnceWith(
        HostWifiDialog,
        jasmine.objectContaining({data: {hostName: 'test-host'}}),
      );
      expect(snackBar.showSuccess).not.toHaveBeenCalled();
    });

    it('tells that the Wi-Fi was saved', () => {
      closeWifiDialogWith({kind: 'saved', ssid: 'lab-a'});

      component.onConfiguration();

      expect(snackBar.showSuccess).toHaveBeenCalledOnceWith(
        'Saved Wi-Fi (lab-a) for test-host.',
      );
    });

    it('tells that the Wi-Fi was removed', () => {
      closeWifiDialogWith({kind: 'removed'});

      component.onConfiguration();

      expect(snackBar.showSuccess).toHaveBeenCalledOnceWith(
        'Removed Wi-Fi from test-host.',
      );
    });
  });

  it('ignores open_config when internal config v2 is disabled', async () => {
    const router = TestBed.inject(Router);
    const navigateSpy = spyOn(router, 'navigate').and.callThrough();

    await router.navigate([], {queryParams: {'open_config': 'shared'}});
    fixture.detectChanges();

    expect((await fixture.getDeferBlocks()).length).toBe(0);
    expect(dialog.open).not.toHaveBeenCalled();
    expect(navigateSpy).toHaveBeenCalledTimes(1);
  });

  describe('when internal config v2 is enabled', () => {
    function stubV2Dialog(): Subject<HostConfigV2DialogResult | undefined> {
      const afterClosed$ = new Subject<HostConfigV2DialogResult | undefined>();
      dialog.open.and.returnValue({
        afterClosed: () => afterClosed$.asObservable(),
      } as MatDialogRef<HostConfigV2Dialog>);
      return afterClosed$;
    }

    async function renderDeferredHost(): Promise<void> {
      fixture.detectChanges();
      for (const block of await fixture.getDeferBlocks()) {
        await block.render(DeferBlockState.Complete);
      }
      fixture.detectChanges();
      await fixture.whenStable();
    }

    beforeEach(() => {
      featureEnablementService.isInternalConfigV2Enabled.and.returnValue(true);
    });

    it('opens HostConfigV2Dialog lazily in Google 1P and allows reopening after close', async () => {
      const firstClosed$ = stubV2Dialog();

      component.onConfiguration();
      component.onConfiguration();
      await renderDeferredHost();

      expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
        autoFocus: false,
        data: {hostName: 'test-host'},
      });

      firstClosed$.next({changed: false});
      firstClosed$.complete();
      fixture.detectChanges();

      dialog.open.calls.reset();
      const secondClosed$ = stubV2Dialog();
      await TestBed.inject(Router).navigate([], {
        queryParams: {'universe': 'google_1p'},
      });
      component.onConfiguration();
      await renderDeferredHost();

      expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
        autoFocus: false,
        data: {hostName: 'test-host'},
      });
      secondClosed$.next({changed: true});
      secondClosed$.complete();
    });

    it('opens the mapped section for open_config and clears the parameter', async () => {
      const router = TestBed.inject(Router);
      const navigateSpy = spyOn(router, 'navigate').and.callThrough();
      const cases: ReadonlyArray<readonly [string, HostConfigV2SectionId]> = [
        ['shared', 'defaults'],
        ['defaults', 'defaults'],
        ['auto', 'admins'],
      ];

      for (const [param, initialSection] of cases) {
        dialog.open.calls.reset();
        navigateSpy.calls.reset();
        const closed$ = stubV2Dialog();

        await router.navigate([], {queryParams: {'open_config': param}});
        await renderDeferredHost();

        expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
          autoFocus: false,
          data: {hostName: 'test-host', initialSection},
        });
        expect(navigateSpy).toHaveBeenCalledWith(
          [],
          jasmine.objectContaining({
            queryParams: {'open_config': null},
            queryParamsHandling: 'merge',
            replaceUrl: true,
          }),
        );
        closed$.next(undefined);
        closed$.complete();
        fixture.detectChanges();
      }

      dialog.open.calls.reset();
      navigateSpy.calls.reset();
      const combinedClosed$ = stubV2Dialog();
      await router.navigate([], {
        queryParams: {'openHostConfig': 'true', 'open_config': 'shared'},
      });
      await renderDeferredHost();
      expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
        autoFocus: false,
        data: {hostName: 'test-host', initialSection: 'defaults'},
      });
      expect(navigateSpy).toHaveBeenCalledWith(
        [],
        jasmine.objectContaining({
          queryParams: {'openHostConfig': null, 'open_config': null},
          queryParamsHandling: 'merge',
          replaceUrl: true,
        }),
      );
      combinedClosed$.next(undefined);
      combinedClosed$.complete();
      fixture.detectChanges();

      dialog.open.calls.reset();
      await router.navigate([], {queryParams: {'open_config': 'other'}});
      fixture.detectChanges();
      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(dialog.open).not.toHaveBeenCalled();
    });

    it('routes openHostConfig=true to HostConfigV2Dialog only in Google 1P', async () => {
      const router = TestBed.inject(Router);
      const navigateSpy = spyOn(router, 'navigate').and.callThrough();
      const closed$ = stubV2Dialog();

      await router.navigate([], {queryParams: {'openHostConfig': 'true'}});
      await renderDeferredHost();

      expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
        autoFocus: false,
        data: {hostName: 'test-host'},
      });
      expect(navigateSpy).toHaveBeenCalledWith(
        [],
        jasmine.objectContaining({
          queryParams: {'openHostConfig': null},
          queryParamsHandling: 'merge',
          replaceUrl: true,
        }),
      );
      closed$.next(undefined);
      closed$.complete();
      fixture.detectChanges();

      dialog.open.calls.reset();
      navigateSpy.calls.reset();
      const v1DialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
      v1DialogRef.afterClosed.and.returnValue(of(undefined));
      dialog.open.and.returnValue(v1DialogRef);

      await router.navigate([], {
        queryParams: {'openHostConfig': 'true', 'universe': 'xiaomi'},
      });
      fixture.detectChanges();
      await fixture.whenStable();

      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(dialog.open).toHaveBeenCalledOnceWith(
        HostConfig,
        jasmine.any(Object),
      );
      expect(navigateSpy).toHaveBeenCalledWith(
        [],
        jasmine.objectContaining({
          queryParams: {'openHostConfig': null},
          queryParamsHandling: 'merge',
          replaceUrl: true,
        }),
      );
    });

    it('ignores open_config and keeps existing flows outside Google 1P or in ATS Wi-Fi', async () => {
      const router = TestBed.inject(Router);
      const navigateSpy = spyOn(router, 'navigate').and.callThrough();
      const dialogRefSpy = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      dialogRefSpy.afterClosed.and.returnValue(of(undefined));
      dialog.open.and.returnValue(dialogRefSpy);

      await router.navigate([], {
        queryParams: {'universe': 'xiaomi', 'open_config': 'shared'},
      });
      fixture.detectChanges();
      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(navigateSpy).toHaveBeenCalledTimes(1);
      component.onConfiguration();
      expect(dialog.open).toHaveBeenCalledOnceWith(
        HostConfig,
        jasmine.any(Object),
      );

      dialog.open.calls.reset();
      navigateSpy.calls.reset();
      const isInternalSpy = spyOn(
        TestBed.inject(EnvUniverseService),
        'isGoogleInternal',
      ).and.returnValue(false);
      await router.navigate([], {queryParams: {'open_config': 'auto'}});
      fixture.detectChanges();
      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(navigateSpy).toHaveBeenCalledTimes(1);
      component.onConfiguration();
      expect(dialog.open).toHaveBeenCalledOnceWith(
        HostConfig,
        jasmine.any(Object),
      );

      dialog.open.calls.reset();
      navigateSpy.calls.reset();
      isInternalSpy.and.returnValue(true);
      featureEnablementService.isHostWifiConfigEnabled.and.returnValue(true);
      await router.navigate([], {queryParams: {'open_config': 'defaults'}});
      fixture.detectChanges();
      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(navigateSpy).toHaveBeenCalledTimes(1);
      component.onConfiguration();
      expect(dialog.open).toHaveBeenCalledOnceWith(
        HostWifiDialog,
        jasmine.any(Object),
      );

      dialog.open.calls.reset();
      navigateSpy.calls.reset();
      featureEnablementService.isHostWifiConfigEnabled.and.returnValue(false);
      featureEnablementService.isHostConfigEnabled.and.returnValue(false);
      await router.navigate([], {queryParams: {'open_config': 'shared'}});
      fixture.detectChanges();
      expect((await fixture.getDeferBlocks()).length).toBe(0);
      expect(navigateSpy).toHaveBeenCalledTimes(1);
      expect(dialog.open).not.toHaveBeenCalled();
    });
  });

  describe('when the host configuration is not enabled', () => {
    beforeEach(() => {
      featureEnablementService.isHostConfigEnabled.and.returnValue(false);
      fixture = TestBed.createComponent(HostActionBar);
      component = fixture.componentInstance;
      fixture.componentRef.setInput('pageData', mockPageData);
      fixture.detectChanges();
    });

    it('should hide the Configuration button but keep the other actions', () => {
      expect(component.getAction('configuration')).toBeUndefined();
      expect(
        fixture.debugElement.query(
          By.css('[data-testid="configuration-button-2xl"]'),
        ),
      ).toBeNull();
      expect(
        fixture.debugElement.query(By.css('[data-testid="debug-button-2xl"]')),
      ).toBeTruthy();
    });

    it('should ignore onConfiguration, e.g. from the openHostConfig deep link', () => {
      component.onConfiguration();
      expect(dialog.open).not.toHaveBeenCalled();
    });
  });

  it('folds secondary actions based on detail-sheet container width', () => {
    const hostFixture = TestBed.createComponent(
      HostActionBarContainerHostComponent,
    );
    hostFixture.componentInstance.pageData.set(mockPageData);
    hostFixture.detectChanges();
    const compiled = hostFixture.nativeElement as HTMLElement;
    const smEl = compiled.querySelector<HTMLElement>('.header-actions-sm')!;
    const xlEl = compiled.querySelector<HTMLElement>('.header-actions-xl')!;
    const twoXlEl = compiled.querySelector<HTMLElement>('.header-actions-2xl')!;

    expect(getComputedStyle(smEl).display).toBe('flex');
    expect(getComputedStyle(xlEl).display).toBe('none');
    expect(getComputedStyle(twoXlEl).display).toBe('none');

    hostFixture.componentInstance.containerWidth.set(780);
    hostFixture.detectChanges();
    expect(getComputedStyle(smEl).display).toBe('none');
    expect(getComputedStyle(xlEl).display).toBe('flex');
    expect(getComputedStyle(twoXlEl).display).toBe('none');

    hostFixture.componentInstance.containerWidth.set(920);
    hostFixture.detectChanges();
    expect(getComputedStyle(smEl).display).toBe('none');
    expect(getComputedStyle(xlEl).display).toBe('none');
    expect(getComputedStyle(twoXlEl).display).toBe('flex');
  });
});

describe('HostActionBar in-SPA route params', () => {
  it('uses route paramMap hostName and forwards queryParams universe', async () => {
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    const comingSoonService = jasmine.createSpyObj<ComingSoonService>(
      'ComingSoonService',
      ['show', 'showForDevice', 'showForHost'],
    );
    const mockEnvironment = jasmine.createSpyObj<Environment>('Environment', [
      'isGoogleInternal',
    ]);
    mockEnvironment.isGoogleInternal.and.returnValue(true);
    const envUniverseService = jasmine.createSpyObj<EnvUniverseService>(
      'EnvUniverseService',
      ['isGoogleInternal', 'isGoogle1P'],
    );
    envUniverseService.isGoogleInternal.and.returnValue(true);
    envUniverseService.isGoogle1P.and.returnValue(true);
    const featureEnablementService =
      jasmine.createSpyObj<FeatureEnablementService>(
        'FeatureEnablementService',
        [
          'isHostConfigEnabled',
          'isHostWifiConfigEnabled',
          'isInternalConfigV2Enabled',
        ],
      );
    featureEnablementService.isHostConfigEnabled.and.returnValue(true);
    featureEnablementService.isHostWifiConfigEnabled.and.returnValue(false);
    featureEnablementService.isInternalConfigV2Enabled.and.returnValue(true);
    const queryParams$ = new Subject<Params>();

    await TestBed.configureTestingModule({
      deferBlockBehavior: DeferBlockBehavior.Manual,
      imports: [HostActionBar, MatTooltipModule, NoopAnimationsModule],
      providers: [
        provideRouter([]),
        {provide: MatDialog, useValue: dialog},
        {provide: ComingSoonService, useValue: comingSoonService},
        {provide: APP_DATA, useValue: {applicationId: 'test-app'}},
        {provide: Environment, useValue: mockEnvironment},
        {provide: EnvUniverseService, useValue: envUniverseService},
        {
          provide: FeatureEnablementService,
          useValue: featureEnablementService,
        },
        {
          provide: ActivatedRoute,
          useValue: {
            queryParams: queryParams$.asObservable(),
            snapshot: {
              paramMap: convertToParamMap({'hostName': 'host-b'}),
              queryParamMap: convertToParamMap({}),
            },
          },
        },
      ],
    }).compileComponents();

    const navigateSpy = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(
      true,
    );
    const fixture = TestBed.createComponent(HostActionBar);
    fixture.componentRef.setInput('pageData', {
      headerInfo: {hostName: 'test-host'},
      overviewContent: {hostName: 'test-host', ip: '127.0.0.1'},
    } as HostOverviewPageData);
    fixture.detectChanges();

    async function renderDeferred(): Promise<void> {
      fixture.detectChanges();
      for (const block of await fixture.getDeferBlocks()) {
        await block.render(DeferBlockState.Complete);
      }
      fixture.detectChanges();
      await fixture.whenStable();
    }

    const firstClosed$ = new Subject<HostConfigV2DialogResult | undefined>();
    dialog.open.and.returnValue({
      afterClosed: () => firstClosed$.asObservable(),
    } as MatDialogRef<HostConfigV2Dialog>);
    queryParams$.next({'open_config': 'shared'});
    await renderDeferred();
    expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
      autoFocus: false,
      data: {hostName: 'host-b', initialSection: 'defaults'},
    });
    expect(navigateSpy).toHaveBeenCalledWith(
      [],
      jasmine.objectContaining({
        queryParams: {'open_config': null},
        queryParamsHandling: 'merge',
        replaceUrl: true,
      }),
    );
    firstClosed$.next(undefined);
    firstClosed$.complete();
    fixture.detectChanges();

    dialog.open.calls.reset();
    const secondClosed$ = new Subject<HostConfigV2DialogResult | undefined>();
    dialog.open.and.returnValue({
      afterClosed: () => secondClosed$.asObservable(),
    } as MatDialogRef<HostConfigV2Dialog>);
    queryParams$.next({'openHostConfig': 'true'});
    await renderDeferred();
    expect(dialog.open).toHaveBeenCalledOnceWith(HostConfigV2Dialog, {
      autoFocus: false,
      data: {hostName: 'host-b'},
    });
    secondClosed$.next(undefined);
    secondClosed$.complete();
    fixture.detectChanges();

    dialog.open.calls.reset();
    const v1DialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    v1DialogRef.afterClosed.and.returnValue(of(undefined));
    dialog.open.and.returnValue(v1DialogRef);
    queryParams$.next({'openHostConfig': 'true', 'universe': 'xiaomi'});
    fixture.detectChanges();
    expect((await fixture.getDeferBlocks()).length).toBe(0);
    expect(dialog.open).toHaveBeenCalledOnceWith(
      HostConfig,
      jasmine.any(Object),
    );
  });
});
