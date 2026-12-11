import {FleetColumnClassPipe} from './fleet_column_class_pipe';

describe('FleetColumnClassPipe', () => {
  it('adds a second class with the colons of the key replaced by dashes', () => {
    const pipe = new FleetColumnClassPipe();

    expect(pipe.transform('host_field::host_name')).toBe(
      'col-host_field::host_name col-host_field--host_name',
    );
  });
});
