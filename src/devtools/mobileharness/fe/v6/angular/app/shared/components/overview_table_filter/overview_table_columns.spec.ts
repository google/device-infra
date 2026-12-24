import {
  createOverviewTableColumns,
  OverviewTableColumn,
} from './overview_table_columns';

const STORAGE_KEY = 'mh_fe_v6_detail_columns_unit_test';

const COLUMNS: readonly OverviewTableColumn[] = [
  {id: 'id', label: 'Test ID', locked: true},
  {id: 'name', label: 'Test Name'},
  {id: 'result', label: 'Result'},
  {id: 'rootCause', label: 'Root Cause', hiddenByDefault: true},
  {id: 'host', label: 'Host'},
];

const DEFAULT_COLUMNS = ['id', 'name', 'result', 'host'];

describe('createOverviewTableColumns', () => {
  beforeEach(() => {
    window.localStorage.removeItem(STORAGE_KEY);
  });

  afterEach(() => {
    window.localStorage.removeItem(STORAGE_KEY);
  });

  it('shows every column but those hidden by default, in table order, and saves nothing', () => {
    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

    expect(columns.displayedColumns()).toEqual(DEFAULT_COLUMNS);
    expect(columns.isDefault()).toBeTrue();
    expect(columns.isShown('rootCause')).toBeFalse();
    expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
  });

  it('saves the shown columns in table order only while they differ from the default', () => {
    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

    columns.setShown('rootCause', true);
    columns.setShown('name', false);

    expect(columns.displayedColumns()).toEqual([
      'id',
      'result',
      'rootCause',
      'host',
    ]);
    expect(columns.isDefault()).toBeFalse();
    expect(JSON.parse(window.localStorage.getItem(STORAGE_KEY)!)).toEqual([
      'id',
      'result',
      'rootCause',
      'host',
    ]);

    columns.setShown('rootCause', false);
    columns.setShown('name', true);

    expect(columns.isDefault()).toBeTrue();
    expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
  });

  it('starts from the saved choice', () => {
    createOverviewTableColumns(COLUMNS, STORAGE_KEY).setShown('host', false);

    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

    expect(columns.displayedColumns()).toEqual(['id', 'name', 'result']);
    expect(columns.isDefault()).toBeFalse();
  });

  it('shows the default columns again on reset and removes the saved choice', () => {
    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);
    columns.setShown('rootCause', true);

    columns.reset();

    expect(columns.displayedColumns()).toEqual(DEFAULT_COLUMNS);
    expect(columns.isDefault()).toBeTrue();
    expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
  });

  it('keeps locked columns shown and ignores unknown columns', () => {
    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

    columns.setShown('id', false);
    columns.setShown('noSuchColumn', true);

    expect(columns.displayedColumns()).toEqual(DEFAULT_COLUMNS);
    expect(window.localStorage.getItem(STORAGE_KEY)).toBeNull();
  });

  it('drops unknown saved IDs and always shows the locked column', () => {
    window.localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify(['rootCause', 'removedColumn', 'name', 7]),
    );

    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

    expect(columns.displayedColumns()).toEqual(['id', 'name', 'rootCause']);
  });

  it('shows the default columns when the saved value is broken or names no known column', () => {
    for (const savedText of [
      'not json',
      'null',
      '{"name": true}',
      '[]',
      '["removedColumn"]',
    ]) {
      window.localStorage.setItem(STORAGE_KEY, savedText);

      expect(
        createOverviewTableColumns(COLUMNS, STORAGE_KEY).displayedColumns(),
      )
        .withContext(savedText)
        .toEqual(DEFAULT_COLUMNS);
    }
  });

  it('is a no-op when setShown keeps the current state or reset runs at defaults', () => {
    const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);
    const initialDisplayed = columns.displayedColumns();
    const setItem = spyOn(Storage.prototype, 'setItem').and.callThrough();
    const removeItem = spyOn(Storage.prototype, 'removeItem').and.callThrough();

    columns.setShown('name', true);
    columns.setShown('rootCause', false);
    columns.reset();

    expect(columns.displayedColumns()).toBe(initialDisplayed);
    expect(setItem).not.toHaveBeenCalled();
    expect(removeItem).not.toHaveBeenCalled();
  });

  it('shows the default columns and keeps changes for the page view when storage throws', () => {
    spyOn(Storage.prototype, 'getItem').and.throwError('SecurityError');
    spyOn(Storage.prototype, 'setItem').and.throwError('QuotaExceededError');
    const removeItem = spyOn(Storage.prototype, 'removeItem').and.throwError(
      'SecurityError',
    );

    try {
      const columns = createOverviewTableColumns(COLUMNS, STORAGE_KEY);

      expect(columns.displayedColumns()).toEqual(DEFAULT_COLUMNS);

      columns.setShown('rootCause', true);

      expect(columns.displayedColumns()).toEqual([
        'id',
        'name',
        'result',
        'rootCause',
        'host',
      ]);

      columns.reset();

      expect(columns.isDefault()).toBeTrue();
    } finally {
      removeItem.and.callThrough();
    }
  });
});
