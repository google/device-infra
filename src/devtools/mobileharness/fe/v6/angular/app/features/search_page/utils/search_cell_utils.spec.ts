import {Indicator} from '../../../core/models/search';
import {
  computeCellKind,
  formatDeviceBreakdownText,
  formatPaginationRange,
  formatUtilizationText,
  getRowsSelectionState,
  getStatusClass,
  isRowSelected,
  toDeviceUtilization,
} from './search_cell_utils';

describe('search_cell_utils', () => {
  describe('computeCellKind', () => {
    it('classifies utilization cells, also with all counts omitted', () => {
      const cell = {utilization: {busy: 1, idle: 0, others: 2}};
      expect(computeCellKind(cell)).toBe('utilization');
      // ESF omits zero counts, so a host without devices arrives as `{}`.
      expect(computeCellKind({utilization: {}})).toBe('utilization');
    });

    it('classifies device breakdown cells, also for a host without devices', () => {
      const cell = {
        deviceBreakdown: {
          total: 2,
          buckets: [
            {title: 'In Service', count: 2, uiState: 'HEALTHY' as const},
          ],
        },
      };
      expect(computeCellKind(cell)).toBe('deviceBreakdown');
      // proto3 JSON prints the breakdown of a host without devices as `{}`.
      expect(computeCellKind({deviceBreakdown: {}})).toBe('deviceBreakdown');
    });
  });

  describe('toDeviceUtilization', () => {
    it('maps printed and omitted zeros alike, with no drill-downs', () => {
      const expected = {
        busy: {count: 7},
        idle: {count: 0},
        others: {count: 0},
      };
      // Envoy prints zero counts; ESF omits them.
      expect(toDeviceUtilization({busy: 7, idle: 0, others: 0})).toEqual(
        expected,
      );
      expect(toDeviceUtilization({busy: 7})).toEqual(expected);
      expect(toDeviceUtilization(undefined)).toBeUndefined();
    });
  });

  describe('formatUtilizationText', () => {
    it('formats the counts with the percentages of the home page', () => {
      // The others percentage is the rest: 100 - 58 - 33.
      expect(formatUtilizationText({busy: 7, idle: 4, others: 1})).toBe(
        'Busy 7 (58%), Idle 4 (33%), Others 1 (9%)',
      );
      expect(formatUtilizationText({})).toBe(
        'Busy 0 (0%), Idle 0 (0%), Others 0 (0%)',
      );
    });
  });

  describe('formatDeviceBreakdownText', () => {
    it('lists the count of each category in the order of the breakdown', () => {
      expect(
        formatDeviceBreakdownText({
          total: 24,
          buckets: [
            {title: 'In Service', count: 20, uiState: 'HEALTHY'},
            {title: 'Needs Manual Repair', count: 3, uiState: 'ERROR'},
            {title: 'In Transition', count: 1, uiState: 'TRANSITIONING'},
          ],
        }),
      ).toBe('In Service 20, Needs Manual Repair 3, In Transition 1');
    });

    it('says so for a host without devices', () => {
      expect(formatDeviceBreakdownText({})).toBe('No devices');
      expect(formatDeviceBreakdownText({total: 0, buckets: []})).toBe(
        'No devices',
      );
    });
  });

  describe('getStatusClass', () => {
    it('evaluates status class from protobuf Indicator enum or number', () => {
      expect(getStatusClass(Indicator.INDICATOR_OK)).toBe('status-ok');
      expect(getStatusClass(Indicator.INDICATOR_ACTIVE)).toBe('status-active');
      expect(getStatusClass(Indicator.INDICATOR_ERROR)).toBe('status-error');
      expect(getStatusClass(Indicator.INDICATOR_NEUTRAL)).toBe(
        'status-neutral',
      );
      expect(getStatusClass(Indicator.INDICATOR_WARNING)).toBe(
        'status-warning',
      );
      expect(getStatusClass(Indicator.INDICATOR_UNSPECIFIED)).toBe(
        'status-neutral',
      );
      expect(getStatusClass(undefined)).toBe('status-neutral');
    });
  });

  describe('getRowsSelectionState', () => {
    it('returns {all: false, some: false} when rows array is empty', () => {
      expect(getRowsSelectionState([], new Set(['dev-1']))).toEqual({
        all: false,
        some: false,
      });
    });

    it('computes none, partial, and full selection states', () => {
      const rows = [{id: 'dev-1'}, {id: 'dev-2'}];
      expect(getRowsSelectionState(rows, new Set())).toEqual({
        all: false,
        some: false,
      });
      expect(getRowsSelectionState(rows, new Set(['dev-1']))).toEqual({
        all: false,
        some: true,
      });
      expect(getRowsSelectionState(rows, new Set(['dev-1', 'dev-2']))).toEqual({
        all: true,
        some: false,
      });
    });
  });

  describe('formatPaginationRange', () => {
    it('returns empty string when start, end, or total is missing or zero', () => {
      expect(formatPaginationRange(undefined, 10, 20)).toBe('');
      expect(formatPaginationRange(1, undefined, 20)).toBe('');
      expect(formatPaginationRange(1, 10, undefined)).toBe('');
      expect(formatPaginationRange(0, 10, 20)).toBe('');
    });

    it('formats range string with optional suffix', () => {
      expect(formatPaginationRange(1, 25, 1250)).toBe('1–25 of 1,250');
      expect(formatPaginationRange(1, 10, 142, ' groups')).toBe(
        '1–10 of 142 groups',
      );
    });
  });

  describe('isRowSelected and getRowsSelectionState with composite keys', () => {
    it('distinguishes duplicate deviceIds across different hosts', () => {
      const errorRowHost1 = {
        id: '000000000000',
        cells: [
          {
            link: {
              text: '000000000000',
              target: {device: {id: '000000000000', hostName: 'host-1.corp'}},
            },
          },
        ],
      };
      const errorRowHost2 = {
        id: '000000000000',
        cells: [
          {
            link: {
              text: '000000000000',
              target: {device: {id: '000000000000', hostName: 'host-2.corp'}},
            },
          },
        ],
      };

      const selected = new Map([
        [
          '000000000000@@host-1.corp',
          {deviceId: '000000000000', hostName: 'host-1.corp'},
        ],
      ]);

      expect(isRowSelected(errorRowHost1, selected)).toBeTrue();
      expect(isRowSelected(errorRowHost2, selected)).toBeFalse();
      expect(
        getRowsSelectionState([errorRowHost1, errorRowHost2], selected),
      ).toEqual({
        all: false,
        some: true,
      });
    });
  });
});
