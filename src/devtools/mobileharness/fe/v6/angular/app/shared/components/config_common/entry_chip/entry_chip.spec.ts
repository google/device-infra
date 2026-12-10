import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {EntryChip} from './entry_chip';

describe('UserAdd Component', () => {
  let component: EntryChip;
  let fixture: ComponentFixture<EntryChip>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        EntryChip,
        NoopAnimationsModule, // This makes test faster and more stable.
      ],
      providers: [provideRouter([])],
    }).compileComponents();

    fixture = TestBed.createComponent(EntryChip);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should add a new entry correctly', () => {
    component.entry = 'test_user';
    component.add();
    fixture.detectChanges();
    expect(component.entries.length).toBe(1);
    expect(component.entries[0]).toBe('test_user');
  });

  it('should add multiple comma-separated entries correctly', () => {
    component.entry = 'user1,user2';
    component.add();
    fixture.detectChanges();
    expect(component.entries).toEqual(['user1', 'user2']);
  });

  it('should trim whitespace from entries', () => {
    component.entry = ' user1 ,  user2 ';
    component.add();
    fixture.detectChanges();
    expect(component.entries).toEqual(['user1', 'user2']);
  });

  it('should de-duplicate entries within the input', () => {
    component.entry = 'user1,user2,user1';
    component.add();
    fixture.detectChanges();
    expect(component.entries).toEqual(['user1', 'user2']);
  });

  it('should de-duplicate against existing entries', () => {
    component.entries = ['user1'];
    component.entry = 'user1,user2';
    component.add();
    fixture.detectChanges();
    expect(component.entries).toEqual(['user1', 'user2']);
  });

  it('should add entry on Enter keypress', () => {
    const inputEl = fixture.nativeElement.querySelector('input');
    inputEl.value = 'test_user';
    inputEl.dispatchEvent(new Event('input')); // Update ngModel
    fixture.detectChanges();

    const event = new KeyboardEvent('keydown', {
      key: 'Enter',
    });
    inputEl.dispatchEvent(event);
    fixture.detectChanges();

    expect(component.entries).toContain('test_user');
  });

  it('should remove a entry correctly', () => {
    component.entries = ['test_user_1', 'test_user_2'];
    fixture.detectChanges();
    component.remove(0);
    fixture.detectChanges();
    expect(component.entries.length).toBe(1);
    expect(component.entries[0]).toBe('test_user_2');
  });

  it('should emit a new array via entriesChange on add and remove without mutating input', () => {
    const initial = ['user1'];
    component.entries = initial;
    const emitSpy = spyOn(component.entriesChange, 'emit');

    component.entry = 'user2';
    component.add();
    expect(emitSpy).toHaveBeenCalledWith(['user1', 'user2']);
    expect(initial).toEqual(['user1']);
    expect(component.entries).not.toBe(initial);

    emitSpy.calls.reset();
    component.entry = 'user1';
    component.add();
    expect(emitSpy).not.toHaveBeenCalled();

    const beforeRemove = component.entries;
    component.remove(1);
    expect(emitSpy).toHaveBeenCalledWith(['user1']);
    expect(beforeRemove).toEqual(['user1', 'user2']);

    emitSpy.calls.reset();
    const afterRemove = component.entries;
    component.remove(-1);
    component.remove(1);
    expect(emitSpy).not.toHaveBeenCalled();
    expect(component.entries).toBe(afterRemove);
  });
});
