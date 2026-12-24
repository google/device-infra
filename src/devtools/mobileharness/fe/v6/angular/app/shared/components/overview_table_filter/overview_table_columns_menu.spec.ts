import {OverlayContainer} from '@angular/cdk/overlay';
import {HarnessLoader, TestKey} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatMenuHarness} from '@angular/material/menu/testing';
import {MatTooltip} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {InfoCard} from '../info_card/info_card';
import {
  createOverviewTableColumns,
  OverviewTableColumn,
} from './overview_table_columns';
import {OverviewTableColumnsMenu} from './overview_table_columns_menu';

const STORAGE_KEY = 'mh_fe_v6_detail_columns_menu_unit_test';

const COLUMNS: readonly OverviewTableColumn[] = [
  {id: 'id', label: 'Test ID', locked: true},
  {id: 'name', label: 'Test Name'},
  {id: 'result', label: 'Result'},
  {id: 'rootCause', label: 'Root Cause', hiddenByDefault: true},
  {id: 'host', label: 'Host'},
];

@Component({
  imports: [InfoCard, OverviewTableColumnsMenu],
  template: `
    <app-info-card
      cardTitle="Child Tests (2)"
      [maximizable]="true"
      [(maximized)]="maximized"
      [(expanded)]="expanded"
    >
      <span operations class="showing-count">Showing 1 of 2 tests</span>
      <app-overview-table-columns-menu operations [columns]="columns" />
      <p>Table</p>
    </app-info-card>
  `,
})
class ColumnsMenuHost {
  readonly maximized = signal(false);
  readonly expanded = signal(true);
  readonly columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);
}

describe('OverviewTableColumnsMenu', () => {
  let fixture: ComponentFixture<ColumnsMenuHost>;
  let host: ColumnsMenuHost;
  let loader: HarnessLoader;
  let overlayContainer: HTMLElement;

  beforeEach(async () => {
    window.localStorage.removeItem(STORAGE_KEY);
    await TestBed.configureTestingModule({
      imports: [ColumnsMenuHost],
      providers: [provideNoopAnimations()],
    }).compileComponents();

    fixture = TestBed.createComponent(ColumnsMenuHost);
    host = fixture.componentInstance;
    loader = TestbedHarnessEnvironment.loader(fixture);
    overlayContainer = TestBed.inject(OverlayContainer).getContainerElement();
    fixture.detectChanges();
  });

  afterEach(() => {
    window.localStorage.removeItem(STORAGE_KEY);
  });

  function columnsButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector(
      'button[aria-label="Columns"]',
    ) as HTMLButtonElement;
  }

  function columnRows(): HTMLElement[] {
    return Array.from(
      overlayContainer.querySelectorAll<HTMLElement>(
        '[role="menuitemcheckbox"]',
      ),
    );
  }

  async function openColumnsMenu(): Promise<MatMenuHarness> {
    const menu = await loader.getHarness(
      MatMenuHarness.with({selector: '.columns-button'}),
    );
    await menu.open();
    return menu;
  }

  it('puts a Columns icon button with a tooltip just left of Maximize in the card header', () => {
    const button = columnsButton();
    const actions = button.closest<HTMLElement>('.header-right')!;
    const menuHost = button.closest('app-overview-table-columns-menu')!;

    expect(menuHost.parentElement).toBe(actions);
    expect(menuHost.previousElementSibling!.classList).toContain(
      'showing-count',
    );
    expect(menuHost.nextElementSibling).toBe(
      actions.querySelector('.maximize-button'),
    );
    expect(button.textContent!.trim()).toBe('view_column');
    expect(
      fixture.debugElement
        .query(By.css('.columns-button'))
        .injector.get(MatTooltip).message,
    ).toBe('Columns');
  });

  it('opens the menu without collapsing the card', async () => {
    const menu = await openColumnsMenu();

    expect(await menu.isOpen()).toBeTrue();
    expect(columnsButton().getAttribute('aria-expanded')).toBe('true');
    expect(host.expanded()).toBeTrue();
  });

  it('lists a checkbox row per column in table order, with the ID column checked, disabled, and locked', async () => {
    const menu = await openColumnsMenu();
    const rows = columnRows();
    const items = await menu.getItems();

    expect(
      rows.map((row) =>
        row.querySelector('.column-option-label')!.textContent!.trim(),
      ),
    ).toEqual(['Test ID', 'Test Name', 'Result', 'Root Cause', 'Host']);
    expect(rows.map((row) => row.getAttribute('aria-checked'))).toEqual([
      'true',
      'true',
      'true',
      'false',
      'true',
    ]);
    expect(await items[0].isDisabled()).toBeTrue();
    expect(rows[0].querySelector('.column-option-lock')!.textContent).toBe(
      'lock',
    );
    expect(
      await Promise.all(
        items.slice(1, rows.length).map((item) => item.isDisabled()),
      ),
    ).toEqual([false, false, false, false]);
    expect(
      rows
        .slice(1)
        .some((row) => row.querySelector('.column-option-lock') !== null),
    ).toBeFalse();
    expect(await items[items.length - 1].getText()).toContain(
      'Reset to default',
    );
    expect(
      overlayContainer.querySelector('.mat-mdc-menu-panel mat-divider'),
    ).not.toBeNull();
  });

  it('shows and hides columns while the menu stays open, and keeps the ID column', async () => {
    const menu = await openColumnsMenu();

    await (await menu.getItems({text: /Root Cause/}))[0].click();

    expect(await menu.isOpen()).toBeTrue();
    expect(host.columns.displayedColumns()).toEqual([
      'id',
      'name',
      'result',
      'rootCause',
      'host',
    ]);
    expect(columnRows()[3].getAttribute('aria-checked')).toBe('true');

    // Enter and Space on a row make the browser click it; the keys alone
    // leave the menu open.
    const [hostRow] = await menu.getItems({text: /Host/});
    await (await hostRow.host()).sendKeys(TestKey.ENTER);
    await (await hostRow.host()).sendKeys(' ');
    await hostRow.click();

    expect(await menu.isOpen()).toBeTrue();
    expect(host.columns.isShown('host')).toBeFalse();

    await (await menu.getItems({text: /Test ID/}))[0].click();

    expect(await menu.isOpen()).toBeTrue();
    expect(host.columns.isShown('id')).toBeTrue();
  });

  it('disables Reset to default while the default columns show, and shows them again from it', async () => {
    const menu = await openColumnsMenu();
    const [reset] = await menu.getItems({text: /Reset to default/});
    const resetSpy = spyOn(host.columns, 'reset').and.callThrough();
    const removeItemSpy = spyOn(
      Storage.prototype,
      'removeItem',
    ).and.callThrough();

    expect(await reset.isDisabled()).toBeTrue();

    await reset.click();

    expect(await menu.isOpen()).toBeTrue();
    expect(resetSpy).not.toHaveBeenCalled();
    expect(removeItemSpy).not.toHaveBeenCalled();

    await (await menu.getItems({text: /Root Cause/}))[0].click();

    expect(await reset.isDisabled()).toBeFalse();
    expect(window.localStorage.getItem(STORAGE_KEY)).not.toBeNull();

    await reset.click();

    expect(await menu.isOpen()).toBeTrue();
    expect(await reset.isDisabled()).toBeTrue();
    expect(resetSpy).toHaveBeenCalledTimes(1);
    expect(host.columns.displayedColumns()).toEqual([
      'id',
      'name',
      'result',
      'host',
    ]);
    expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
  });

  it('closes on Escape and returns focus to the Columns button', async () => {
    const menu = await openColumnsMenu();
    const items = await menu.getItems();

    expect(overlayContainer.contains(document.activeElement)).toBeTrue();

    await (await items[1].host()).sendKeys(TestKey.ESCAPE);

    expect(await menu.isOpen()).toBeFalse();
    expect(document.activeElement).toBe(columnsButton());
  });

  it('closes on a click outside and returns focus to the Columns button', async () => {
    const menu = await openColumnsMenu();

    (
      overlayContainer.querySelector('.cdk-overlay-backdrop') as HTMLElement
    ).click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(await menu.isOpen()).toBeFalse();
    expect(document.activeElement).toBe(columnsButton());
    expect(host.expanded()).toBeTrue();
  });

  it('closes only the menu on Escape over a maximized card', async () => {
    host.maximized.set(true);
    fixture.detectChanges();
    const menu = await openColumnsMenu();
    const items = await menu.getItems();

    expect(overlayContainer.contains(document.activeElement)).toBeTrue();

    await (await items[1].host()).sendKeys(TestKey.ESCAPE);

    expect(await menu.isOpen()).toBeFalse();
    expect(host.maximized()).toBeTrue();
    expect(
      fixture.nativeElement.querySelector('app-info-card').classList,
    ).toContain('is-maximized');
    expect(document.activeElement).toBe(columnsButton());
  });
});
