import {Pipe, PipeTransform} from '@angular/core';

import {formatPlural} from '../utils/plural_utils';

/**
 * Formats a count with its noun, adding "s" unless the count is one (e.g.
 * "1 device", "1,200 devices").
 */
@Pipe({
  name: 'plural',
  standalone: true,
})
export class PluralPipe implements PipeTransform {
  transform(count: number, word: string): string {
    return formatPlural(count, word);
  }
}
