import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {DeviceWifi} from '../../../../core/models/device_config_models';
import {WifiFormComponent} from './wifi_form';

const LAB_A: DeviceWifi = {ssid: 'lab-a', psk: 'secret', scanSsid: false};
const LAB_B: DeviceWifi = {ssid: 'lab-b', psk: '', scanSsid: true};

describe('WifiFormComponent', () => {
  let fixture: ComponentFixture<WifiFormComponent>;
  let form: WifiFormComponent;

  function queryAll(selector: string): HTMLElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLElement>(selector));
  }

  function getInputs(): HTMLInputElement[] {
    return queryAll('input[matInput]') as HTMLInputElement[];
  }

  function getText(): string {
    return (fixture.nativeElement.textContent as string).replace(/\s+/g, ' ');
  }

  async function render(wifi: DeviceWifi = {ssid: ''}): Promise<void> {
    fixture = TestBed.createComponent(WifiFormComponent);
    form = fixture.componentInstance;
    fixture.componentRef.setInput('wifi', wifi);
    fixture.componentRef.setInput('suggestions', [
      {wifi: LAB_A, usedOnOtherHostsCount: 12},
      {wifi: LAB_B, usedOnOtherHostsCount: 1},
    ]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [WifiFormComponent, NoopAnimationsModule],
    }).compileComponents();
  });

  it('shows the network in its fields', async () => {
    await render(LAB_A);

    const [ssid, psk] = getInputs();
    expect(ssid.value).toBe('lab-a');
    expect(psk.value).toBe('secret');
    expect(psk.type).toBe('password');
    expect(
      fixture.nativeElement.querySelector('mat-checkbox input').checked,
    ).toBeFalse();
  });

  it('starts in the network name in a dialog, with the networks used elsewhere closed', async () => {
    fixture = TestBed.createComponent(WifiFormComponent);
    fixture.componentRef.setInput('wifi', {ssid: ''});
    fixture.componentRef.setInput('suggestions', [
      {wifi: LAB_A, usedOnOtherHostsCount: 1},
    ]);
    fixture.componentRef.setInput('variant', 'dialog');
    fixture.detectChanges();
    await fixture.whenStable();

    expect(document.activeElement).toBe(getInputs()[0]);
    expect(document.querySelectorAll('mat-option').length).toBe(0);
  });

  it('leaves the focus alone inline', async () => {
    await render();

    expect(document.activeElement).not.toBe(getInputs()[0]);
  });

  it('keeps the labels of the fields above them', async () => {
    await render();

    const floating = queryAll('.mdc-floating-label--float-above').map((label) =>
      label.textContent?.trim(),
    );
    expect(floating).toEqual(['Network name (SSID)', 'Password']);
  });

  it('reports what the user enters', async () => {
    await render();

    form.setSsid('new-net');
    form.patch({psk: 'pw'});
    form.patch({scanSsid: true});

    expect(form.wifi()).toEqual({ssid: 'new-net', psk: 'pw', scanSsid: true});
  });

  it('shows and hides the password', async () => {
    await render(LAB_A);

    queryAll('button[matSuffix]')[0].click();
    fixture.detectChanges();

    expect(getInputs()[1].type).toBe('text');
  });

  it('offers the networks used elsewhere and narrows them by the typed name', async () => {
    await render();

    expect(form.options()).toEqual([
      {
        wifi: LAB_A,
        securityText: 'Password protected',
        usedOnOtherHostsCount: 12,
      },
      {
        wifi: LAB_B,
        securityText: 'Open network, Hidden',
        usedOnOtherHostsCount: 1,
      },
    ]);

    form.setSsid('LAB-B');

    expect(form.options().map((option) => option.wifi.ssid)).toEqual(['lab-b']);
  });

  it('emits only the selected network when clicking a suggestion', async () => {
    await render();
    getInputs()[0].focus();
    fixture.detectChanges();
    await fixture.whenStable();
    const changed = jasmine.createSpy('changed');
    form.wifi.subscribe(changed);

    document.querySelector<HTMLElement>('mat-option')!.click();

    expect(changed).toHaveBeenCalledOnceWith(LAB_A);
  });

  it('does not transfer selection to another network on reopen or clear', async () => {
    await render();
    const [ssid] = getInputs();
    ssid.focus();
    fixture.detectChanges();
    await fixture.whenStable();
    const second = form.options()[1];
    document.querySelector<HTMLElement>('mat-option')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(form.options()[0]).toBe(second);

    ssid.click();
    fixture.detectChanges();
    await fixture.whenStable();
    const remaining = document.querySelectorAll('mat-option');
    expect(remaining.length).toBe(1);
    expect(remaining[0].textContent).toContain('lab-b');
    expect(remaining[0].getAttribute('aria-selected')).toBe('false');

    form.clear();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(document.querySelectorAll('mat-option').length).toBe(2);
    expect(
      document.querySelector('mat-option[aria-selected="true"]'),
    ).toBeNull();
  });

  it('shows the status instead of stale suggestions', async () => {
    await render();
    fixture.componentRef.setInput('suggestionsStatus', 'Loading networks');
    getInputs()[0].focus();
    fixture.detectChanges();
    await fixture.whenStable();

    const options = document.querySelectorAll('mat-option');
    expect(options.length).toBe(1);
    expect(options[0].textContent?.trim()).toBe('Loading networks');
  });

  it('closes suggestions before submitting a typed name on Enter', async () => {
    await render();
    const [ssid] = getInputs();
    ssid.focus();
    ssid.value = 'lab';
    ssid.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(document.querySelector('mat-option')).not.toBeNull();
    const submitted = jasmine.createSpy('submitted').and.callFake(() => {
      expect(document.querySelector('mat-option')).toBeNull();
    });
    form.submitted.subscribe(submitted);

    ssid.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', cancelable: true}),
    );

    expect(submitted).toHaveBeenCalledTimes(1);
  });

  it('fills all fields from a picked network and offers all networks again', async () => {
    await render();
    form.setSsid('lab');

    form.useWifi(LAB_B);

    expect(form.wifi()).toEqual(LAB_B);
    expect(form.options().map((option) => option.wifi.ssid)).toEqual(['lab-a']);
  });

  it('does not narrow the networks by a name that was not typed', async () => {
    await render({ssid: 'lab'});

    expect(form.options().length).toBe(2);
  });

  it('leaves out the network that is already in the form', async () => {
    await render(LAB_A);

    expect(form.options().map((option) => option.wifi.ssid)).toEqual(['lab-b']);

    form.patch({psk: 'other'});

    expect(form.options().length).toBe(2);
  });

  it('offers all the networks used elsewhere', async () => {
    await render();
    fixture.componentRef.setInput(
      'suggestions',
      Array.from({length: 10}, (unused, index) => ({
        wifi: {ssid: `net-${index}`},
        usedOnOtherHostsCount: 1,
      })),
    );

    expect(form.options().length).toBe(10);
  });

  it('offers to clear the fields inline once a field has a value', async () => {
    await render(LAB_A);

    queryAll('.wf-clear')[0].click();
    fixture.detectChanges();

    expect(form.wifi()).toEqual({ssid: '', psk: '', scanSsid: false});
    expect(getText()).not.toContain('Clear fields');
  });

  it('does not offer to clear the fields in a dialog', async () => {
    await render(LAB_A);

    fixture.componentRef.setInput('variant', 'dialog');
    fixture.detectChanges();

    expect(getText()).not.toContain('Clear fields');
  });

  it('explains the fields in a dialog', async () => {
    await render();
    expect(getText()).toContain('SSID is not broadcast');

    fixture.componentRef.setInput('variant', 'dialog');
    fixture.detectChanges();

    expect(getText()).toContain('Leave empty for an open network.');
    expect(getText()).toContain(
      'Enable when this network does not broadcast its SSID.',
    );
  });

  it('reports Enter in a field', async () => {
    await render(LAB_A);
    const submitted = jasmine.createSpy('submitted');
    form.submitted.subscribe(submitted);

    getInputs()[1].dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', cancelable: true}),
    );

    expect(submitted).toHaveBeenCalledTimes(1);
  });

  it('supports stableLayout, maxSuggestions, hasPsk, meta, and context line', async () => {
    await render();
    fixture.componentRef.setInput('stableLayout', true);
    fixture.componentRef.setInput('emptyText', 'No default Wi-Fi.');
    fixture.componentRef.setInput('maxSuggestions', 2);
    fixture.componentRef.setInput('showContextLine', true);
    fixture.componentRef.setInput('contextText', 'Matches host default.');
    fixture.componentRef.setInput('contextActionLabel', 'Use host default');
    fixture.componentRef.setInput('suggestions', [
      {
        wifi: {ssid: 'corp-1', scanSsid: true},
        hasPsk: true,
        meta: 'Preset',
      },
      {wifi: {ssid: 'corp-2'}, meta: ''},
      {wifi: {ssid: 'corp-3'}, usedOnOtherHostsCount: 2},
    ]);
    const onContext = jasmine.createSpy<() => void>('contextAction');
    form.contextAction.subscribe(onContext);
    fixture.detectChanges();

    expect(form.options()).toEqual([
      {
        wifi: {ssid: 'corp-1', psk: '', scanSsid: true},
        securityText: 'Password protected, hidden',
        usedOnOtherHostsCount: 0,
        hasPsk: true,
        meta: 'Preset',
      },
      {
        wifi: {ssid: 'corp-2', psk: '', scanSsid: false},
        securityText: 'Open network',
        usedOnOtherHostsCount: 0,
        meta: '',
      },
    ]);
    const supports = queryAll('.wf-support');
    expect(supports[0].textContent?.trim()).toBe('No default Wi-Fi.');
    expect(supports[1].textContent?.trim()).toBe(
      'Leave empty for an open network.',
    );
    expect(queryAll('.wf-clear')[0].getAttribute('aria-hidden')).toBe('true');

    form.patch({scanSsid: true});
    fixture.detectChanges();
    expect(form.problem()).toBe('Enter a network name, or clear the fields.');
    expect(supports[0].textContent?.trim()).toBe(
      'Enter a network name, or clear the fields.',
    );
    expect(supports[0].getAttribute('aria-live')).toBe('polite');
    expect(queryAll('.wf-clear')[0].getAttribute('aria-hidden')).toBeNull();

    queryAll('.wf-context-btn')[0].click();
    expect(onContext).toHaveBeenCalledTimes(1);
    form.focus();
    expect(document.activeElement).toBe(getInputs()[0]);
  });

  it('keeps hasPsk suggestions without psk and requires a password when picked', async () => {
    await render({ssid: 'host-net', psk: '', scanSsid: true});
    fixture.componentRef.setInput('stableLayout', true);
    fixture.componentRef.setInput('suggestions', [
      {
        wifi: {ssid: 'host-net', psk: '', scanSsid: true},
        hasPsk: true,
        meta: 'Default on this host',
      },
    ]);
    fixture.detectChanges();

    expect(form.options().map((option) => option.wifi.ssid)).toEqual([
      'host-net',
    ]);

    const [ssid, psk] = getInputs();
    ssid.focus();
    fixture.detectChanges();
    await fixture.whenStable();
    const option = document.querySelector<HTMLElement>('mat-option')!;
    expect(option.getAttribute('aria-selected')).toBe('false');
    option.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(form.wifi()).toEqual({ssid: 'host-net', psk: '', scanSsid: true});
    expect(form.passwordRequired()).toBeTrue();
    expect(document.activeElement).toBe(psk);
    expect(form.problem()).toBe('Enter the password for this network.');
    const [ssidField, pskField] = queryAll('mat-form-field');
    const [ssidSupport, pskSupport] = queryAll('.wf-support');
    expect(ssidField.classList.contains('wf-field-invalid')).toBeFalse();
    expect(ssidSupport.textContent?.trim()).toBe('');
    expect(pskSupport.textContent?.trim()).toBe(
      'Enter the password for this network.',
    );
    expect(pskField.classList.contains('wf-field-invalid')).toBeFalse();
    expect(pskSupport.classList.contains('wf-error')).toBeFalse();
    expect(psk.getAttribute('aria-invalid')).not.toBe('true');
    expect(pskSupport.getAttribute('aria-live')).toBe('off');

    psk.dispatchEvent(new FocusEvent('blur'));
    fixture.detectChanges();
    expect(pskField.classList.contains('wf-field-invalid')).toBeTrue();
    expect(pskSupport.classList.contains('wf-error')).toBeTrue();
    expect(psk.getAttribute('aria-invalid')).toBe('true');
    expect(pskSupport.getAttribute('aria-live')).toBe('polite');

    form.patch({psk: 'entered-pw'});
    fixture.detectChanges();
    expect(form.problem()).toBe('');
    expect(pskField.classList.contains('wf-field-invalid')).toBeFalse();

    form.setSsid('other-net');
    form.patch({psk: ''});
    fixture.detectChanges();
    expect(form.passwordRequired()).toBeFalse();
    expect(form.problem()).toBe('');
    expect(pskSupport.textContent?.trim()).toBe(
      'Leave empty for an open network.',
    );
  });

  it('handles useWifi requirePassword, focus flagging, SSID precedence, and clear', async () => {
    await render();
    fixture.componentRef.setInput('stableLayout', true);
    fixture.detectChanges();
    const [ssid, psk] = getInputs();
    const [, pskField] = queryAll('mat-form-field');

    form.useWifi(
      {ssid: 'corp-net', psk: 'ignored', scanSsid: true},
      {requirePassword: true},
    );
    fixture.detectChanges();
    expect(form.wifi()).toEqual({ssid: 'corp-net', psk: '', scanSsid: true});
    expect(form.passwordRequired()).toBeTrue();
    expect(document.activeElement).toBe(psk);

    ssid.focus();
    form.focus();
    fixture.detectChanges();
    expect(document.activeElement).toBe(psk);
    expect(pskField.classList.contains('wf-field-invalid')).toBeTrue();

    // Calling useWifi again clears the prior blur/focus error.
    form.useWifi(
      {ssid: 'corp-net', psk: '', scanSsid: false},
      {requirePassword: true},
    );
    fixture.detectChanges();
    expect(pskField.classList.contains('wf-field-invalid')).toBeFalse();

    // Missing SSID takes precedence over a missing required password.
    form.patch({ssid: '   ', scanSsid: true});
    fixture.detectChanges();
    expect(form.problem()).toBe('Enter a network name, or clear the fields.');
    form.focus();
    expect(document.activeElement).toBe(ssid);

    form.useWifi(LAB_B);
    expect(form.passwordRequired()).toBeFalse();

    form.useWifi({ssid: 'corp-net'}, {requirePassword: true});
    form.clear();
    expect(form.passwordRequired()).toBeFalse();
    expect(form.problem()).toBe('');
  });

  it('shows stored-password placeholder and hides the eye toggle only in stableLayout', async () => {
    await render({ssid: 'host-net', psk: '', scanSsid: false});
    fixture.componentRef.setInput('hasStoredPassword', true);
    fixture.detectChanges();
    const [, psk] = getInputs();
    const toggle = queryAll('button[matSuffix]')[0];
    expect(psk.placeholder).toBe('Optional (open network)');
    expect(toggle.classList.contains('wf-off')).toBeFalse();

    fixture.componentRef.setInput('stableLayout', true);
    fixture.detectChanges();
    const [, pskSupport] = queryAll('.wf-support');
    expect(psk.placeholder).toBe('Password is set');
    expect(pskSupport.textContent?.trim()).toBe(
      'Leave empty to keep the host\u2019s password.',
    );
    expect(toggle.classList.contains('wf-off')).toBeTrue();
    expect(toggle.getAttribute('aria-hidden')).toBe('true');
    expect(toggle.getAttribute('tabindex')).toBe('-1');

    form.patch({psk: 'new-pw'});
    fixture.detectChanges();
    expect(psk.placeholder).toBe('');
    expect(pskSupport.textContent?.trim()).toBe(
      'Leave empty for an open network.',
    );
    expect(toggle.classList.contains('wf-off')).toBeFalse();
    expect(toggle.getAttribute('aria-hidden')).toBeNull();
    expect(toggle.getAttribute('tabindex')).toBeNull();
  });
});
