import {ComponentFixture, TestBed} from '@angular/core/testing';

import {
  ConfigPropertyFormComponent,
  getHostPropertyKeyProblem,
} from './property_form';

describe('getHostPropertyKeyProblem', () => {
  it('flags detected, control, and extra blocked keys case-insensitively', () => {
    expect(getHostPropertyKeyProblem(' HOST_IP ')).toBe(
      'host_ip is detected automatically and can\u2019t be set here.',
    );
    expect(getHostPropertyKeyProblem('device_config_mode')).toBe(
      'device_config_mode decides how devices are configured. ' +
        'It can\u2019t be set here.',
    );
    expect(getHostPropertyKeyProblem('config_pusher_mode')).toBe(
      'config_pusher_mode is set by Config Pusher. It can\u2019t be set here.',
    );
    expect(getHostPropertyKeyProblem('custom_lock', ['CUSTOM_LOCK'])).toBe(
      'custom_lock can\u2019t be set here.',
    );
    expect(getHostPropertyKeyProblem('rack')).toBe('');
  });
});

describe('ConfigPropertyFormComponent', () => {
  function render(
    inputs: Record<string, unknown> = {},
  ): ComponentFixture<ConfigPropertyFormComponent> {
    const fixture = TestBed.createComponent(ConfigPropertyFormComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  function setCell(
    fixture: ComponentFixture<ConfigPropertyFormComponent>,
    input: HTMLInputElement,
    value: string,
  ): void {
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigPropertyFormComponent],
    }).compileComponents();
  });

  it('renders a definition list or None in read-only mode', () => {
    const empty = render({'readOnly': true});
    expect(
      (empty.nativeElement as HTMLElement).textContent?.trim(),
    ).toBe('None');

    const filled = render({
      'readOnly': true,
      'properties': [{key: 'rack', value: 'r1'}],
    });
    const root = filled.nativeElement as HTMLElement;
    expect(root.querySelector('dt')?.textContent).toBe('rack');
    expect(root.querySelector('dd')?.textContent).toBe('r1');
    expect(root.querySelector('input')).toBeNull();
  });

  it('adds, validates, focuses first problem, removes, and resets rows', async () => {
    const fixture = render({'properties': [{key: 'rack', value: 'r1'}]});
    const root = fixture.nativeElement as HTMLElement;
    const comp = fixture.componentInstance;
    expect(comp.isDirty()).toBeFalse();

    root.querySelector<HTMLButtonElement>('.cpf-add')!.click();
    fixture.detectChanges();
    await fixture.whenStable();

    const keys = root.querySelectorAll<HTMLInputElement>(
      'input[aria-label="Key"]',
    );
    const vals = root.querySelectorAll<HTMLInputElement>(
      'input[aria-label="Value"]',
    );
    const msgs = root.querySelectorAll('.cpf-row-msg');
    expect(document.activeElement).toBe(keys[1]);
    expect(comp.problemCount()).toBe(1);
    expect(msgs[1].textContent?.trim()).toBe('');

    setCell(fixture, keys[1], 'host_os');
    expect(msgs[1].textContent?.trim()).toBe(
      'host_os is detected automatically and can\u2019t be set here.',
    );

    setCell(fixture, keys[1], 'rack');
    setCell(fixture, vals[1], ' r1 ');
    expect(msgs[1].textContent?.trim()).toBe('Already listed.');

    setCell(fixture, keys[1], 'zone');
    setCell(fixture, vals[1], '');
    comp.focusFirstProblem();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(msgs[1].textContent?.trim()).toBe('Enter a value.');
    expect(document.activeElement).toBe(vals[1]);

    setCell(fixture, vals[1], 'us-west');
    expect(comp.problemCount()).toBe(0);
    expect(comp.isDirty()).toBeTrue();
    expect(comp.draft()).toEqual([
      {key: 'rack', value: 'r1'},
      {key: 'zone', value: 'us-west'},
    ]);

    root.querySelectorAll<HTMLButtonElement>('.cpf-remove')[1].click();
    fixture.detectChanges();
    expect(comp.isDirty()).toBeFalse();

    comp.fill([{key: 'tier', value: '1'}]);
    fixture.detectChanges();
    expect(comp.isDirty()).toBeTrue();
    comp.reset();
    fixture.detectChanges();
    expect(comp.draft()).toEqual([{key: 'rack', value: 'r1'}]);
  });

  it('tracks touched state per field, links aria-describedby, and prevents remove blur', async () => {
    const first = render();
    const second = render();
    const root = first.nativeElement as HTMLElement;
    const secondRoot = second.nativeElement as HTMLElement;

    root.querySelector<HTMLButtonElement>('.cpf-add')!.click();
    secondRoot.querySelector<HTMLButtonElement>('.cpf-add')!.click();
    first.detectChanges();
    second.detectChanges();
    await first.whenStable();

    const keyInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Key"]',
    )!;
    const valueInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Value"]',
    )!;
    const msg = root.querySelector<HTMLElement>('.cpf-row-msg')!;
    const secondMsg = secondRoot.querySelector<HTMLElement>('.cpf-row-msg')!;
    expect(msg.id).toMatch(/^config-property-form-/);
    expect(msg.id).not.toBe(secondMsg.id);

    setCell(first, keyInput, 'zone');
    keyInput.dispatchEvent(new Event('blur'));
    first.detectChanges();

    expect(valueInput.getAttribute('aria-invalid')).toBeNull();
    expect(valueInput.getAttribute('aria-describedby')).toBeNull();
    expect(msg.textContent?.trim()).toBe('');

    const mouseDown = new MouseEvent('mousedown', {cancelable: true});
    root.querySelector<HTMLButtonElement>('.cpf-remove')!.dispatchEvent(
      mouseDown,
    );
    expect(mouseDown.defaultPrevented).toBeTrue();

    valueInput.dispatchEvent(new Event('blur'));
    first.detectChanges();

    expect(valueInput.getAttribute('aria-invalid')).toBe('true');
    expect(valueInput.getAttribute('aria-describedby')).toBe(msg.id);
    expect(keyInput.getAttribute('aria-describedby')).toBeNull();
    expect(msg.textContent?.trim()).toBe('Enter a value.');
  });
});
