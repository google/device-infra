import {
  ApplicationRef,
  ChangeDetectionStrategy,
  Component,
  signal,
} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatDialog} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {ConfigBlockedGroup} from '../../../core/models/device_config_models';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';

import {FailureBannerCopy} from './bulk_v2_copy';
import {
  BulkV2ShellView,
  BulkV2WizardShellComponent,
} from './bulk_v2_wizard_shell';

@Component({
  template: `
    <app-bulk-v2-wizard-shell
      dialogTitle="Configure owners"
      noun="device"
      [targetIds]="['d1', 'd2']"
      [targetHostNames]="['h1', 'h2']"
      [steps]="['Choose action', 'Review']"
      [activeStepIndex]="activeStep()"
      [view]="view()"
      [loadError]="loadError()"
      [blockedGroups]="blockedGroups()"
      [dockError]="dockError()"
      [showBack]="showBack()"
      [canProceed]="canProceed()"
      [nextBusy]="nextBusy()"
      [hasReviewGroups]="hasReviewGroups()"
      [selectedCount]="selectedCount()"
      [changingCount]="changingCount()"
      [applyDone]="applyDone()"
      [applyTotal]="applyTotal()"
      [updatedCount]="updatedCount()"
      [failures]="failures()"
      [unsureCount]="unsureCount()"
      [retryCount]="retryCount()"
      [successFacts]="successFacts()"
      [doneText]="doneText()"
      (closeRequested)="events.push('close')"
      (retryLoad)="events.push('retryLoad')"
      (back)="events.push('back')"
      (next)="events.push('next')"
      (apply)="events.push('apply')"
      (retryFailed)="events.push('retryFailed')"
    >
      <p class="projected-step">Step body</p>
      <span done-extra class="projected-extra">Follow-up</span>
    </app-bulk-v2-wizard-shell>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [BulkV2WizardShellComponent],
})
class ShellHost {
  readonly view = signal<BulkV2ShellView>('loading');
  readonly activeStep = signal(0);
  readonly loadError = signal<unknown>(null);
  readonly blockedGroups = signal<readonly ConfigBlockedGroup[]>([]);
  readonly dockError = signal<FailureBannerCopy | null>(null);
  readonly showBack = signal(false);
  readonly canProceed = signal(false);
  readonly nextBusy = signal(false);
  readonly hasReviewGroups = signal(false);
  readonly selectedCount = signal(0);
  readonly changingCount = signal(0);
  readonly applyDone = signal(0);
  readonly applyTotal = signal(0);
  readonly updatedCount = signal(0);
  readonly failures = signal<readonly ApplyFailure[]>([]);
  readonly unsureCount = signal(0);
  readonly retryCount = signal(0);
  readonly successFacts = signal('');
  readonly doneText = signal('');
  readonly events: string[] = [];
}

function findButton(root: HTMLElement, label: string): HTMLButtonElement {
  const button = Array.from(root.querySelectorAll('button')).find(
    (el) => el.textContent?.trim() === label,
  );
  expect(button).withContext(`button "${label}"`).toBeDefined();
  return button!;
}

describe('BulkV2WizardShellComponent', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ShellHost, MatTestDialogOpenerModule, NoopAnimationsModule],
      providers: [provideRouter([])],
    }).compileComponents();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
  });

  async function openShell() {
    const opener = MatTestDialogOpener.withComponent(ShellHost);
    const fixture = TestBed.createComponent(opener);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const root = document.querySelector<HTMLElement>(
      'app-bulk-v2-wizard-shell',
    );
    expect(root).not.toBeNull();
    return {
      fixture,
      host: fixture.componentInstance.dialogRef.componentInstance,
      root: root!,
    };
  }

  async function flush(
    fixture: ComponentFixture<MatTestDialogOpener<ShellHost>>,
  ) {
    const appRef = TestBed.inject(ApplicationRef);
    fixture.detectChanges();
    appRef.tick();
    await fixture.whenStable();
    appRef.tick();
  }

  it('renders loading, load error retry, and all-blocked views', async () => {
    const {fixture, host, root} = await openShell();
    expect(root.textContent).toContain('Loading current values\u2026');
    expect(root.querySelector('app-config-step-bar')).not.toBeNull();
    expect(findButton(root, 'Next').disabled).toBeTrue();

    host.loadError.set(new Error('Unavailable'));
    host.view.set('load_error');
    await flush(fixture);
    expect(root.textContent).toContain('Couldn\u2019t load the current values.');
    findButton(root, 'Try again').click();

    host.blockedGroups.set([
      {
        reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
        devices: [{deviceId: 'd1', hostName: 'h1'}],
      },
    ]);
    host.view.set('all_blocked');
    await flush(fixture);
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    findButton(root, 'Close').click();

    expect(host.events).toEqual(['retryLoad', 'close']);
  });

  it('projects step content, shows docked errors, and keeps Apply width stable', async () => {
    const {fixture, host, root} = await openShell();

    host.view.set('step');
    host.showBack.set(true);
    host.canProceed.set(true);
    host.dockError.set({
      title: 'Couldn\u2019t prepare the review',
      detail: 'Nothing was changed. Try again.',
    });
    await flush(fixture);
    expect(root.querySelector('.projected-step')?.textContent).toBe('Step body');
    expect(root.textContent).toContain('Couldn\u2019t prepare the review');
    findButton(root, 'Back').click();
    findButton(root, 'Next').click();

    host.nextBusy.set(true);
    await flush(fixture);
    expect(findButton(root, 'Next').disabled).toBeTrue();
    expect(findButton(root, 'Back').disabled).toBeTrue();

    host.nextBusy.set(false);
    host.view.set('review');
    host.activeStep.set(1);
    host.hasReviewGroups.set(true);
    host.selectedCount.set(1);
    host.changingCount.set(2);
    await flush(fixture);
    const applyBtn = findButton(root, 'Apply to 1 device');
    expect(
      applyBtn.querySelector('.c1-hold-width-label')?.getAttribute('data-widest'),
    ).toBe('Apply to 2 devices');
    applyBtn.click();

    host.hasReviewGroups.set(false);
    await flush(fixture);
    expect(findButton(root, 'Close')).toBeDefined();
    expect(host.events).toEqual(['back', 'next', 'apply']);
  });

  it('renders applying, clean success with extra slot, and partial failure retry', async () => {
    const {fixture, host, root} = await openShell();

    host.view.set('applying');
    host.applyDone.set(100);
    host.applyTotal.set(150);
    await flush(fixture);
    expect(root.querySelector('app-config-selected-targets')).toBeNull();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(root.textContent).toContain('Applying to 150 devices');
    expect(root.textContent).toContain('100 of 150 done');

    host.view.set('done');
    host.updatedCount.set(2);
    host.successFacts.set('1 already matched.');
    host.doneText.set('Access changes can take up to 5 minutes.');
    await flush(fixture);
    expect(root.textContent).toContain('2 devices updated');
    expect(root.textContent).toContain('1 already matched.');
    expect(root.textContent).toContain('Access changes can take up to 5 minutes.');
    expect(root.querySelector('.projected-extra')?.textContent).toBe('Follow-up');

    host.updatedCount.set(1);
    host.failures.set([{id: 'd2', reason: 'Busy'}]);
    host.retryCount.set(1);
    await flush(fixture);
    expect(root.textContent).toContain('1 device could not be updated');
    expect(root.textContent).toContain('Host name');
    expect(root.textContent).toContain('Not reported');
    findButton(root, 'Try again with 1 device').click();
    findButton(root, 'Done').click();

    expect(host.events).toEqual(['retryFailed', 'close']);
  });
});
