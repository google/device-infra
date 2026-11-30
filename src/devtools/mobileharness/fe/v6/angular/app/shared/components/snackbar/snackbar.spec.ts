import {HarnessLoader} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {TestBed} from '@angular/core/testing';
import {MatButtonHarness} from '@angular/material/button/testing';
import {MatIconHarness} from '@angular/material/icon/testing';
import {MAT_SNACK_BAR_DATA, MatSnackBarRef} from '@angular/material/snack-bar';

import {SnackBar, SnackBarData} from './snackbar';

describe('SnackBar', () => {
  let snackBarRef: jasmine.SpyObj<MatSnackBarRef<SnackBar>>;

  beforeEach(() => {
    snackBarRef = jasmine.createSpyObj<MatSnackBarRef<SnackBar>>(
      'MatSnackBarRef',
      ['dismiss'],
    );
  });

  /** Renders a snackbar for the given data. */
  function render(data: SnackBarData): {
    element: HTMLElement;
    loader: HarnessLoader;
  } {
    TestBed.configureTestingModule({
      imports: [SnackBar],
      providers: [
        {provide: MAT_SNACK_BAR_DATA, useValue: data},
        {provide: MatSnackBarRef, useValue: snackBarRef},
      ],
    });
    const fixture = TestBed.createComponent(SnackBar);
    fixture.detectChanges();
    return {
      element: fixture.nativeElement as HTMLElement,
      loader: TestbedHarnessEnvironment.loader(fixture),
    };
  }

  /** Returns the leading status icon, or null for a text-only snackbar. */
  function getStatusIcon(
    loader: HarnessLoader,
  ): Promise<MatIconHarness | null> {
    return loader.getHarnessOrNull(
      MatIconHarness.with({selector: '.status-icon'}),
    );
  }

  it('shows a green check_circle icon on success snackbars', async () => {
    const {loader} = render({
      message: 'Device data refreshed.',
      icon: 'check_circle',
      type: 'success',
    });

    const icon = await getStatusIcon(loader);
    const host = await icon!.host();

    expect(await icon!.getName()).toBe('check_circle');
    expect(await host.getCssValue('color')).toBe('rgb(129, 201, 149)');
    expect(await host.hasClass('spin-animation')).toBeFalse();
  });

  it('shows a red error icon on error snackbars', async () => {
    const {loader} = render({
      message: 'Failed to refresh device data.',
      icon: 'error',
      type: 'error',
    });

    const icon = await getStatusIcon(loader);
    const host = await icon!.host();

    expect(await icon!.getName()).toBe('error');
    expect(await host.getCssValue('color')).toBe('rgb(242, 184, 181)');
    expect(await host.hasClass('spin-animation')).toBeFalse();
  });

  it('shows a spinning blue sync icon on in-progress snackbars', async () => {
    const {loader} = render({
      message: 'Refreshing device data...',
      icon: 'sync',
      type: 'inprogress',
    });

    const icon = await getStatusIcon(loader);
    const host = await icon!.host();

    expect(await icon!.getName()).toBe('sync');
    expect(await host.getCssValue('color')).toBe('rgb(168, 199, 250)');
    expect(await host.hasClass('spin-animation')).toBeTrue();
  });

  it('marks the status icon as decorative for screen readers', async () => {
    const {loader} = render({
      message: 'Device data refreshed.',
      icon: 'check_circle',
      type: 'success',
    });

    const host = await (await getStatusIcon(loader))!.host();

    expect(await host.getAttribute('aria-hidden')).toBe('true');
  });

  it('shows info snackbars as text only', async () => {
    const {element, loader} = render({
      message: 'Checking device quarantine status...',
      icon: 'info',
      type: 'info',
    });

    expect(await getStatusIcon(loader)).toBeNull();
    expect(element.querySelector('.main-content')?.textContent?.trim()).toBe(
      'Checking device quarantine status...',
    );
  });

  it('shows warning snackbars as text only', async () => {
    const {element, loader} = render({
      message: 'Only one filter per key is supported.',
      icon: 'warning',
      type: 'warning',
    });

    expect(await getStatusIcon(loader)).toBeNull();
    expect(element.querySelector('.main-content')?.textContent?.trim()).toBe(
      'Only one filter per key is supported.',
    );
  });

  it('shows the close icon in the light message text color', async () => {
    const {loader} = render({
      message: 'Failed to refresh device data.',
      icon: 'error',
      type: 'error',
    });

    const closeIcon = await loader.getHarness(
      MatIconHarness.with({name: 'close'}),
    );
    const host = await closeIcon.host();

    expect(await host.getCssValue('color')).toBe('rgb(242, 242, 242)');
  });

  it('dismisses the snackbar when the close button is clicked', async () => {
    const {loader} = render({
      message: 'Device data refreshed.',
      icon: 'check_circle',
      type: 'success',
    });
    const closeButton = await loader.getHarness(
      MatButtonHarness.with({selector: '.close-button'}),
    );

    await closeButton.click();

    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
  });
});
