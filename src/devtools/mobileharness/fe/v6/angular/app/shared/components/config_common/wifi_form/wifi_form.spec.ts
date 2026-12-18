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
      {wifi: LAB_A, usageCount: 12},
      {wifi: LAB_B, usageCount: 1},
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

  it('reports what the user enters', async () => {
    await render();

    form.setSsid('new-net');
    form.setPsk('pw');
    form.setScanSsid(true);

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
      {wifi: LAB_A, securityText: 'Password protected', usageCount: 12},
      {wifi: LAB_B, securityText: 'Open network, Hidden', usageCount: 1},
    ]);

    form.setSsid('LAB-B');

    expect(form.options().map((option) => option.wifi.ssid)).toEqual(['lab-b']);
  });

  it('fills all fields from a picked network and offers all networks again', async () => {
    await render();
    form.setSsid('lab');

    form.useWifi(LAB_B);

    expect(form.wifi()).toEqual(LAB_B);
    expect(form.options().length).toBe(2);
  });

  it('does not narrow the networks by a name that was not typed', async () => {
    await render(LAB_A);

    expect(form.options().length).toBe(2);
  });

  it('offers to clear the fields only when asked to and a field has a value', async () => {
    await render(LAB_A);
    expect(getText()).not.toContain('Clear fields');

    fixture.componentRef.setInput('showsClear', true);
    fixture.detectChanges();
    queryAll('.wf-clear')[0].click();
    fixture.detectChanges();

    expect(form.wifi()).toEqual({ssid: '', psk: '', scanSsid: false});
    expect(getText()).not.toContain('Clear fields');
  });

  it('explains the fields when they are stacked', async () => {
    await render();
    expect(getText()).toContain('SSID is not broadcast');

    fixture.componentRef.setInput('isStacked', true);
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
});
