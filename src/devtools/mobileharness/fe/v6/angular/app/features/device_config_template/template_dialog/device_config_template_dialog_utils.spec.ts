import {getDriftLabel} from './device_config_template_dialog_utils';

describe('getDriftLabel', () => {
  it('tells how many devices differ', () => {
    expect(getDriftLabel(1, 98)).toBe('1 device differs');
    expect(getDriftLabel(12, 98)).toBe('12 devices differ');
    expect(getDriftLabel(1200, 5000)).toBe('1,200 devices differ');
  });

  it('tells that all devices match when none differs', () => {
    expect(getDriftLabel(0, 1)).toBe('Matches 1 device');
    expect(getDriftLabel(0, 98)).toBe('Matches all 98 devices');
  });

  it('is empty when the controller has no devices', () => {
    expect(getDriftLabel(0, 0)).toBe('');
  });
});
