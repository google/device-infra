/**
 * @fileoverview Pure pipe building the classes of a fleet table cell.
 */

import {Pipe, PipeTransform} from '@angular/core';

/**
 * Builds the classes of the fleet table cells of a column from its key:
 * `col-<key>`, and `col-<key>` with each ':' replaced by '-'. Stylesheets match
 * the second one: Angular rewrites any ':host' in a component stylesheet, so a
 * selector can't hold keys such as host_field::host_name (see `css-safe-key()`
 * in shared/styles/fleet_column_widths.scss). As a pure pipe, it reruns only
 * when the key changes.
 */
@Pipe({name: 'fleetColumnClass'})
export class FleetColumnClassPipe implements PipeTransform {
  transform(key: string): string {
    return `col-${key} col-${key.split(':').join('-')}`;
  }
}
