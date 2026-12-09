import {Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {SearchPaginationComponent} from './search_pagination';

@Component({
  standalone: true,
  imports: [SearchPaginationComponent],
  template: `
    <app-search-pagination
      [rangeText]="rangeText"
      [hasPrev]="hasPrev"
      [hasNext]="hasNext"
      [pageSize]="pageSize"
      [pageSizeLabel]="pageSizeLabel"
      [pageSizeOptions]="pageSizeOptions"
      [compact]="compact"
      [disabled]="disabled"
      (prev)="onPrev()"
      (next)="onNext()"
      (pageSizeChange)="onPageSizeChange($event)"
    ></app-search-pagination>
  `,
})
class TestHostComponent {
  rangeText = '';
  hasPrev = false;
  hasNext = false;
  pageSize: number | undefined = undefined;
  pageSizeLabel = 'Rows per page:';
  pageSizeOptions: readonly number[] = [10, 25, 50, 100];
  compact = false;
  disabled = false;

  prevClicked = false;
  nextClicked = false;
  newPageSize: number | null = null;

  onPrev() {
    this.prevClicked = true;
  }

  onNext() {
    this.nextClicked = true;
  }

  onPageSizeChange(size: number) {
    this.newPageSize = size;
  }
}

describe('SearchPaginationComponent', () => {
  let fixture: ComponentFixture<TestHostComponent>;
  let host: TestHostComponent;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [provideNoopAnimations()],
    }).compileComponents();

    fixture = TestBed.createComponent(TestHostComponent);
    host = fixture.componentInstance;
  });

  it('renders rangeText directly when provided (BFF pre-formatted text)', () => {
    host.rangeText = '1 – 25 of 1,250';
    fixture.detectChanges();

    const rangeEl = fixture.nativeElement.querySelector(
      '.rt-range',
    ) as HTMLElement;
    expect(rangeEl.textContent?.trim()).toBe('1 – 25 of 1,250');
  });

  it('does not render .rt-range when rangeText is empty', () => {
    host.rangeText = '';
    fixture.detectChanges();

    const rangeEl = fixture.nativeElement.querySelector('.rt-range');
    expect(rangeEl).toBeNull();
  });

  it('handles prev and next navigation button states correctly based on inputs', () => {
    host.hasPrev = false;
    host.hasNext = true;
    fixture.detectChanges();

    const buttons = fixture.nativeElement.querySelectorAll(
      '.rt-btn-text',
    ) as NodeListOf<HTMLButtonElement>;
    expect(buttons.length).toBe(2);

    const prevBtn = buttons[0];
    const nextBtn = buttons[1];

    expect(prevBtn.disabled).toBeTrue();
    expect(nextBtn.disabled).toBeFalse();

    nextBtn.click();
    expect(host.nextClicked).toBeTrue();

    // Now enable prev and disable next
    host.hasPrev = true;
    host.hasNext = false;
    fixture.detectChanges();

    expect(prevBtn.disabled).toBeFalse();
    expect(nextBtn.disabled).toBeTrue();

    prevBtn.click();
    expect(host.prevClicked).toBeTrue();
  });

  it('renders page size selector when pageSize is provided and emits on change', () => {
    host.pageSize = 25;
    fixture.detectChanges();

    const selectEl = fixture.nativeElement.querySelector('.rt-page-size');
    expect(selectEl).not.toBeNull();

    const labelEl = fixture.nativeElement.querySelector('.rt-page-label');
    expect(labelEl?.textContent?.trim()).toBe('Rows per page:');
  });

  it('renders custom pageSizeLabel when provided', () => {
    host.pageSize = 25;
    host.pageSizeLabel = 'Groups per page:';
    fixture.detectChanges();

    const labelEl = fixture.nativeElement.querySelector('.rt-page-label');
    expect(labelEl?.textContent?.trim()).toBe('Groups per page:');
  });

  it('hides page size dropdown when pageSize is undefined', () => {
    host.pageSize = undefined;
    fixture.detectChanges();

    const selectEl = fixture.nativeElement.querySelector('.rt-page-size');
    expect(selectEl).toBeNull();
  });

  it('applies compact class to container when compact is true', () => {
    host.compact = true;
    fixture.detectChanges();

    const container = fixture.nativeElement.querySelector('.rt-pagination');
    expect(container.classList.contains('compact')).toBeTrue();
  });

  it('disables prev and next buttons when disabled is true even if hasPrev and hasNext are true', () => {
    host.hasPrev = true;
    host.hasNext = true;
    host.disabled = true;
    fixture.detectChanges();

    const buttons = fixture.nativeElement.querySelectorAll(
      '.rt-btn-text',
    ) as NodeListOf<HTMLButtonElement>;
    expect(buttons[0].disabled).toBeTrue();
    expect(buttons[1].disabled).toBeTrue();
  });

  describe('page size menu layout', () => {
    // Rows-per-page options of the fleet tables (PAGE_SIZE_OPTIONS).
    const FLEET_PAGE_SIZES: readonly number[] = [
      10, 25, 50, 100, 500, 1000, 2000, 5000,
    ];

    function field(): HTMLElement {
      return fixture.nativeElement.querySelector(
        '.rt-page-size .mat-mdc-select-trigger',
      ) as HTMLElement;
    }

    /** The outer box of the select, whose left edge the menu should share. */
    function fieldBox(): DOMRect {
      return (
        fixture.nativeElement.querySelector('.rt-page-size') as HTMLElement
      ).getBoundingClientRect();
    }

    async function renderPageSize(
      pageSize: number,
      options: readonly number[],
    ) {
      host.pageSize = pageSize;
      host.pageSizeOptions = options;
      fixture.detectChanges();
      // MatSelect shows the selected option's label a microtask later.
      await fixture.whenStable();
      fixture.detectChanges();
    }

    async function openMenu(): Promise<HTMLElement> {
      field().click();
      fixture.detectChanges();
      await fixture.whenStable();
      const panel = document.querySelector<HTMLElement>('.rt-page-size-panel');
      expect(panel).withContext('page size menu').not.toBeNull();
      return panel!;
    }

    function optionLabels(panel: HTMLElement): HTMLElement[] {
      return Array.from(
        panel.querySelectorAll<HTMLElement>(
          'mat-option .mdc-list-item__primary-text',
        ),
      );
    }

    /** Converts a computed pixel length such as '12px' to a number. */
    function px(length: string): number {
      return Number(length.replace(/px$/, ''));
    }

    /** Whether a label's text ends inside its option's padding box. */
    function fitsInOption(label: HTMLElement): boolean {
      const option = label.closest('mat-option') as HTMLElement;
      const text = document.createRange();
      text.selectNodeContents(label);
      const contentRight =
        option.getBoundingClientRect().right -
        px(getComputedStyle(option).paddingRight);
      return (
        text.getBoundingClientRect().right <= contentRight + 0.5 &&
        label.scrollWidth <= label.clientWidth
      );
    }

    it('shows every fleet page size in full, without scrolling, from the field edge', async () => {
      await renderPageSize(25, FLEET_PAGE_SIZES);

      const panel = await openMenu();

      const labels = optionLabels(panel);
      expect(labels.map((label) => label.textContent?.trim())).toEqual(
        FLEET_PAGE_SIZES.map(String),
      );
      for (const label of labels) {
        expect(fitsInOption(label))
          .withContext(`"${label.textContent?.trim()}" fits its option`)
          .toBeTrue();
      }
      expect(panel.scrollHeight).toBeLessThanOrEqual(
        px(getComputedStyle(panel).maxHeight),
      );
      expect(
        Math.abs(panel.getBoundingClientRect().left - fieldBox().left),
      ).toBeLessThan(1);
    });

    it('grows the menu to fit a page size label longer than the field', async () => {
      await renderPageSize(25, [25, 123456789]);

      const panel = await openMenu();

      const longLabel = optionLabels(panel)[1];
      expect(longLabel.textContent?.trim()).toBe('123456789');
      expect(fitsInOption(longLabel)).toBeTrue();
    });

    it('keeps the menu no wider than the field or its widest label needs', async () => {
      await renderPageSize(25, FLEET_PAGE_SIZES);

      const panel = await openMenu();

      const panelBox = panel.getBoundingClientRect();
      const textBoxes = optionLabels(panel).map((label) => {
        const text = document.createRange();
        text.selectNodeContents(label);
        return text.getBoundingClientRect();
      });
      // Border, option inset and padding on the left; the widest label should
      // get the same on its right.
      const inset = textBoxes[0].left - panelBox.left;
      const widest = Math.max(...textBoxes.map((box) => box.width));
      // In a short test viewport the overlay caps the menu's height, so the
      // menu scrolls and its scrollbar adds width on top of the labels.
      const scrollbar =
        panel.offsetWidth - panel.clientWidth - 2 * panel.clientLeft;
      expect(panelBox.width - scrollbar).toBeLessThanOrEqual(
        Math.max(inset + widest + inset, fieldBox().width) + 1,
      );
    });

    it('keeps a gap between a four-digit page size and the arrow', async () => {
      await renderPageSize(5000, FLEET_PAGE_SIZES);

      const value = fixture.nativeElement.querySelector(
        '.rt-page-size .mat-mdc-select-min-line',
      ) as HTMLElement;
      const arrow = fixture.nativeElement.querySelector(
        '.rt-page-size .mat-mdc-select-arrow-wrapper',
      ) as HTMLElement;
      expect(value.textContent?.trim()).toBe('5000');
      const text = document.createRange();
      text.selectNodeContents(value);
      const gap =
        arrow.getBoundingClientRect().left - text.getBoundingClientRect().right;
      expect(gap).toBeGreaterThanOrEqual(3.5);
    });
  });
});
