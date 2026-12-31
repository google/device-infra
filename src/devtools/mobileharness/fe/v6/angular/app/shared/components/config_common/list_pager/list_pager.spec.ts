import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigListPagerComponent, initialPageCount} from './list_pager';

describe('ConfigListPagerComponent', () => {
  let fixture: ComponentFixture<ConfigListPagerComponent>;

  function getButtons(): HTMLButtonElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button'));
  }

  function render(count: number, first: number, step = 50): void {
    fixture = TestBed.createComponent(ConfigListPagerComponent);
    fixture.componentRef.setInput('count', count);
    fixture.componentRef.setInput('first', first);
    fixture.componentRef.setInput('step', step);
    fixture.componentRef.setInput(
      'visibleCount',
      initialPageCount(count, first),
    );
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigListPagerComponent],
    }).compileComponents();
  });

  it('shows the full list and hides controls when count is at most first plus one', () => {
    expect(initialPageCount(5, 5)).toBe(5);
    expect(initialPageCount(6, 5)).toBe(6);
    expect(initialPageCount(7, 5)).toBe(5);

    render(6, 5);

    expect((fixture.nativeElement as HTMLElement).hidden).toBeTrue();
    expect(getButtons().length).toBe(0);
  });

  it('reveals items in steps of 50 and focuses Show fewer on the final step', async () => {
    render(70, 5);
    const [more, fewer] = getButtons();
    expect(more.textContent?.trim()).toBe('Show 50 more');
    expect(more.hidden).toBeFalse();
    expect(fewer.hidden).toBeTrue();

    more.focus();
    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.componentInstance.visibleCount()).toBe(55);
    expect(more.textContent?.trim()).toBe('Show 15 more');
    expect(fewer.hidden).toBeFalse();
    expect(document.activeElement).toBe(more);

    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.componentInstance.visibleCount()).toBe(70);
    expect(more.hidden).toBeTrue();
    expect(fewer.hidden).toBeFalse();
    expect(document.activeElement).toBe(fewer);
  });

  it('keeps Show more reachable when count shrinks to first plus one', async () => {
    render(20, 5);
    const host = fixture.nativeElement as HTMLElement;

    fixture.componentRef.setInput('count', 6);
    fixture.detectChanges();

    const [more] = getButtons();
    expect(host.hidden).toBeFalse();
    expect(more.textContent?.trim()).toBe('Show 1 more');

    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.componentInstance.visibleCount()).toBe(6);
    expect(host.hidden).toBeTrue();
    expect(getButtons().length).toBe(0);
  });

  it('collapses back to first and returns focus to the Show more button', async () => {
    render(20, 5);
    const host = fixture.nativeElement as HTMLElement;
    const scrollSpy = spyOn(host, 'scrollIntoView');
    const [more, fewer] = getButtons();
    more.click();
    fixture.detectChanges();
    expect(more.hidden).toBeTrue();

    fewer.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.componentInstance.visibleCount()).toBe(5);
    expect(more.hidden).toBeFalse();
    expect(fewer.hidden).toBeTrue();
    expect(scrollSpy).toHaveBeenCalledOnceWith({block: 'nearest'});
    expect(document.activeElement).toBe(more);
  });
});
