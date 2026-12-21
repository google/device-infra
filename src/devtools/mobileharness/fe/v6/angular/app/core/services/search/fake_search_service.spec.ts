import {TestBed} from '@angular/core/testing';
import {APP_DATA, AppData} from '../../models/app_data';
import {
  AllSiteIdType,
  Filter,
  FleetChipResolverResponse,
  FleetColumnCatalogResponse,
  FleetFilterKeyCatalogResponse,
  FleetGroupByKeyCatalogResponse,
  FleetPromotedKeysResponse,
  FleetSearchConfig,
  FleetSearchResults,
  FleetSuggestionResponse,
  FleetValueListResponse,
  IntComparisonOperator,
  ResolveAllSiteQueryResponse,
  Row,
  SearchEntity,
  TjsEntity,
  TjsFilter,
  TjsResolveChipsResponse,
  TjsSearchConfig,
  TjsSearchResponse,
  TjsSuggestionResponse,
} from '../../models/search';
import {
  MOCK_DEVICE_SCENARIOS,
  MOCK_HOST_SCENARIOS,
  MOCK_JOB_SCENARIOS,
  MOCK_SESSION_SCENARIOS,
  MOCK_TEST_SCENARIOS,
} from '../mock_data';
import {FAKE_FAILURE_RATE_STORAGE_KEY} from '../mock_data/fake_failure_rate';
import {FakeSearchService} from './fake_search_service';
import {SEARCH_SERVICE} from './search_service';

/** The status of a mock device row, which the fake sends as a plain text cell. */
function deviceStatusOf(row: Row): string {
  return (row.cells?.[2]?.text?.value || '').toUpperCase();
}

describe('FakeSearchService', () => {
  let service: FakeSearchService;
  const mockAppData: AppData = {
    email: 'qiupingf@google.com',
  } as AppData;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        {provide: APP_DATA, useValue: mockAppData},
        {provide: SEARCH_SERVICE, useClass: FakeSearchService},
      ],
    });
    service = TestBed.inject(SEARCH_SERVICE) as FakeSearchService;
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  describe('getFleetSearchConfig', () => {
    it('should return host config with host defaults and host total count', (done) => {
      service
        .getFleetSearchConfig({entity: SearchEntity.SEARCH_ENTITY_HOST})
        .subscribe((config: FleetSearchConfig) => {
          expect(config.columns?.defaults).toBeDefined();
          const keys = config.columns!.defaults!.map((c) => c.key);
          expect(keys).toContain('id');
          expect(keys).toContain('hostName');
          expect(keys).toContain('status');
          expect(keys).toContain('type');
          expect(keys).toContain('owner');
          expect(keys).toContain('model');
          expect(config.landing?.browseAllCount).toBeGreaterThanOrEqual(0);
          done();
        });
    });

    it('should return device config with device defaults and device total count', (done) => {
      service
        .getFleetSearchConfig({entity: SearchEntity.SEARCH_ENTITY_DEVICE})
        .subscribe((config: FleetSearchConfig) => {
          expect(config.columns?.defaults).toBeDefined();
          expect(config.landing?.browseAllCount).toBeGreaterThanOrEqual(0);
          done();
        });
    });
  });

  describe('searchFleet', () => {
    it('should return device rows when entity is SEARCH_ENTITY_DEVICE', (done) => {
      service
        .searchFleet({entity: SearchEntity.SEARCH_ENTITY_DEVICE})
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat).toBeDefined();
          expect(res.flat!.total).toBeGreaterThan(0);
          expect(res.flat!.rows?.length).toBeGreaterThan(0);
          expect(res.flat!.rangeStart).toBe(1);
          done();
        });
    });

    it('should return host rows when entity is SEARCH_ENTITY_HOST', (done) => {
      service
        .searchFleet({entity: SearchEntity.SEARCH_ENTITY_HOST})
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat).toBeDefined();
          expect(res.flat!.total).toBeGreaterThan(0);
          expect(res.flat!.rows?.length).toBeGreaterThan(0);
          done();
        });
    });

    it('should return empty rows for unknown entity', (done) => {
      service
        .searchFleet({entity: SearchEntity.SEARCH_ENTITY_UNSPECIFIED})
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat?.total).toBe(0);
          expect(res.flat?.rows?.length).toBe(0);
          expect(res.flat?.rangeStart).toBe(0);
          done();
        });
    });

    it('should filter rows by field::status (non-negated)', (done) => {
      const filters: Filter[] = [
        {
          key: 'field::status',
          simple: {
            values: [{value: 'IDLE'}],
            negated: false,
          },
        },
      ];
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          filters,
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat).toBeDefined();
          const rows = res.flat!.rows || [];
          expect(rows.length).toBeGreaterThan(0);
          for (const row of rows) {
            expect(deviceStatusOf(row)).toBe('IDLE');
          }
          done();
        });
    });

    it('should filter rows by field::status (negated)', (done) => {
      const filters: Filter[] = [
        {
          key: 'field::status',
          simple: {
            values: [{value: 'IDLE'}],
            negated: true,
          },
        },
      ];
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          filters,
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat).toBeDefined();
          const rows = res.flat!.rows || [];
          expect(rows.length).toBeGreaterThan(0);
          for (const row of rows) {
            expect(deviceStatusOf(row)).not.toBe('IDLE');
          }
          done();
        });
    });

    it('should filter rows by host::ats_controller', (done) => {
      const filters: Filter[] = [
        {
          key: 'host::ats_controller',
          simple: {
            values: [{value: 'lab'}],
          },
        },
      ];
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          filters,
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat).toBeDefined();
          for (const row of res.flat!.rows || []) {
            const host = (row.cells?.[1]?.text?.value || '').toLowerCase();
            expect(host).toContain('lab');
          }
          done();
        });
    });

    it('should pass through unrecognized filter keys', (done) => {
      const filters: Filter[] = [
        {
          key: 'unknown::key',
          simple: {
            values: [{value: 'anything'}],
          },
        },
      ];
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          filters,
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat?.total).toBeGreaterThan(0);
          done();
        });
    });

    it('should handle pagination with pageSize and pageToken', (done) => {
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          flat: {
            page: {
              pageSize: 2,
              pageToken: '1',
            },
          },
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat?.rows?.length).toBeLessThanOrEqual(2);
          expect(res.flat?.rangeStart).toBe(2);
          expect(res.flat?.prevPageToken).toBe('0');
          done();
        });
    });

    it('should not return nextPageToken when offset + pageSize exceeds total', (done) => {
      service
        .searchFleet({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          flat: {
            page: {
              pageSize: 1000,
            },
          },
        })
        .subscribe((res: FleetSearchResults) => {
          expect(res.flat?.nextPageToken).toBeUndefined();
          expect(res.flat?.prevPageToken).toBeUndefined();
          done();
        });
    });
  });

  describe('getFleetSuggestions', () => {
    it('should return default key suggestions when input is empty', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: '',
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(8);
          expect(res.items![0].label).toBe('Add filter');
          expect(res.items![0].mainText?.[0]?.text).toBe('Status');
          done();
        });
    });

    it('should label active filters as Modify filter when input is empty', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: '',
          filters: [{key: 'field::status'}],
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          const statusItem = res.items!.find(
            (item) => item.openPicker?.key === 'field::status',
          );
          expect(statusItem?.label).toBe('Modify filter');
          expect(statusItem?.mainText?.[0]?.text).toBe('Status');
          done();
        });
    });

    it('should match known values by value and handle pluralization', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: 'android',
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBeGreaterThan(0);
          const item = res.items![0];
          expect(item.mainText?.[0]?.text).toBe('Type are ');
          expect(item.mainText?.[1]?.text).toBe('ANDROID');
          done();
        });
    });

    it('should match known values by name and singularization', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: 'model',
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBeGreaterThan(0);
          const item = res.items![0];
          expect(item.mainText?.[0]?.text).toBe('Model is ');
          done();
        });
    });

    it('should format active filter matching known value as Modify filter with direct apply', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: 'pixel 8',
          filters: [
            {
              key: 'dim::model',
              simple: {values: [{value: 'Pixel 7'}]},
            },
          ],
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBeGreaterThan(0);
          expect(res.items![0].label).toBe('Modify filter');
          expect(res.items![0].mainText?.[0]?.text).toBe('Model: add ');
          expect(res.items![0].mainText?.[1]?.text).toBe('Pixel 8');
          expect(res.items![0].countPrefix).toBe('+');
          expect(res.items![0].applyFilter?.pillCondition).toBe('2');
          expect(res.items![0].applyFilter?.resultingFilter).toEqual({
            key: 'dim::model',
            simple: {values: [{value: 'Pixel 7'}, {value: 'Pixel 8'}]},
          });
          done();
        });
    });

    it('should skip active-chip value suggestion when active filter is negated, complex, or already contains the value', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: 'pixel 8',
          filters: [
            {
              key: 'dim::model',
              simple: {negated: true, values: [{value: 'Pixel 7'}]},
            },
          ],
        })
        .subscribe((negatedRes: FleetSuggestionResponse) => {
          expect(
            negatedRes.items!.some(
              (item) => item.applyFilter?.resultingFilter?.key === 'dim::model',
            ),
          ).toBeFalse();

          service
            .getFleetSuggestions({
              entity: SearchEntity.SEARCH_ENTITY_DEVICE,
              input: 'pixel 8',
              filters: [
                {
                  key: 'dim::model',
                  complex: {startsWith: {value: 'Pixel'}},
                },
              ],
            })
            .subscribe((complexRes: FleetSuggestionResponse) => {
              expect(
                complexRes.items!.some(
                  (item) =>
                    item.applyFilter?.resultingFilter?.key === 'dim::model',
                ),
              ).toBeFalse();

              service
                .getFleetSuggestions({
                  entity: SearchEntity.SEARCH_ENTITY_DEVICE,
                  input: 'pixel 8',
                  filters: [
                    {
                      key: 'dim::model',
                      simple: {values: [{value: 'Pixel 8'}]},
                    },
                  ],
                })
                .subscribe((duplicateRes: FleetSuggestionResponse) => {
                  expect(
                    duplicateRes.items!.some(
                      (item) =>
                        item.applyFilter?.resultingFilter?.key === 'dim::model',
                    ),
                  ).toBeFalse();
                  done();
                });
            });
        });
    });

    it('should fallback to search_query filter when input matches no known values', (done) => {
      service
        .getFleetSuggestions({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          input: 'random_custom_query_12345',
        })
        .subscribe((res: FleetSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(1);
          const fallback = res.items![0];
          expect(fallback.label).toBe('Add filter');
          expect(fallback.mainText?.[0]?.text).toBe('Search ');
          expect(fallback.mainText?.[1]?.text).toBe(
            'random_custom_query_12345',
          );
          expect(fallback.applyFilter?.resultingFilter?.key).toBe(
            'search_query',
          );
          done();
        });
    });
  });

  describe('resolveFleetChips', () => {
    it('should map filters to filterChips and groupByKeys to groupByChips', (done) => {
      service
        .resolveFleetChips({
          filters: [
            {
              key: 'field::status',
              simple: {values: [{value: 'IDLE'}]},
            },
          ],
          groupByKeys: ['dim::model'],
        })
        .subscribe((res: FleetChipResolverResponse) => {
          expect(res.filterChips).toBeDefined();
          expect(res.filterChips!.length).toBe(1);
          expect(res.filterChips![0].valid?.pillKey).toBe('field::status');
          expect(res.filterChips![0].valid?.pillCondition).toBe('IDLE');

          expect(res.groupByChips).toBeDefined();
          expect(res.groupByChips!.length).toBe(1);
          expect(res.groupByChips![0].valid?.pillKey).toBe('dim::model');
          expect(res.groupByChips![0].valid?.displayName).toBe('dim::model');
          done();
        });
    });

    it('should format intComparison conditions (including omitted 0 value) and set canCompareInt metadata', (done) => {
      service
        .resolveFleetChips({
          filters: [
            {
              key: 'dim::battery_level',
              complex: {
                intComparison: {
                  operator:
                    IntComparisonOperator.INT_COMPARISON_OPERATOR_GREATER_THAN,
                  value: 20,
                },
              },
            },
            {
              key: 'device_field::sdk_version',
              complex: {
                intComparison: {
                  operator:
                    IntComparisonOperator.INT_COMPARISON_OPERATOR_GREATER_THAN_OR_EQUAL,
                  value: 26,
                },
              },
            },
            {
              key: 'dim::battery_temperature',
              complex: {
                intComparison: {
                  operator:
                    IntComparisonOperator.INT_COMPARISON_OPERATOR_LESS_THAN,
                  value: 38,
                },
              },
            },
            {
              key: 'dim::hinge_angle',
              complex: {
                intComparison: {
                  operator:
                    IntComparisonOperator.INT_COMPARISON_OPERATOR_LESS_THAN_OR_EQUAL,
                },
              },
            },
            {
              key: 'dim::model',
              simple: {values: [{value: 'Pixel 8'}]},
            },
          ],
        })
        .subscribe((res: FleetChipResolverResponse) => {
          expect(res.filterChips?.map((c) => c.valid?.pillCondition)).toEqual([
            '> 20',
            '\u2265 26',
            '< 38',
            '\u2264 0',
            'Pixel 8',
          ]);
          expect(
            res.filterChips?.map((c) => c.valid?.metadata?.canCompareInt),
          ).toEqual([true, true, true, true, false]);
          done();
        });
    });

    it('should handle empty filters and groupByKeys', (done) => {
      service
        .resolveFleetChips({})
        .subscribe((res: FleetChipResolverResponse) => {
          expect(res.filterChips).toEqual([]);
          expect(res.groupByChips).toEqual([]);
          done();
        });
    });

    it('should return invalid result for unknown keys', (done) => {
      service
        .resolveFleetChips({
          filters: [{key: 'invalid_key'}],
          groupByKeys: ['unknown_key'],
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
        })
        .subscribe((res: FleetChipResolverResponse) => {
          expect(res.filterChips?.[0].invalid?.reason).toContain(
            'Unknown device filter key: invalid_key',
          );
          expect(res.groupByChips?.[0].invalid?.reason).toContain(
            'Unknown device group-by key: unknown_key',
          );
          done();
        });
    });
  });

  describe('getFleetValueList', () => {
    it('should return plain value list for uuid, device_id, and host_name', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'device_id',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.plain).toBeDefined();
          done();
        });
    });

    it('should return counted value list for status', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'field::status',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.counted).toBeDefined();
          done();
        });
    });

    it('should return counted value list for model', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'dim::model',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.counted).toBeDefined();
          done();
        });
    });

    it('should return counted value list for type', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'field::type',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.counted).toBeDefined();
          done();
        });
    });

    it('should return counted value list for owner', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'field::owner',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.counted).toBeDefined();
          done();
        });
    });

    it('should return default counted value list for unknown key', (done) => {
      service
        .getFleetValueList({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          key: 'other_unknown_key',
        })
        .subscribe((res: FleetValueListResponse) => {
          expect(res.counted).toBeDefined();
          done();
        });
    });
  });

  describe('getFleetPromotedKeys', () => {
    it('should return promoted keys', (done) => {
      service
        .getFleetPromotedKeys({entity: SearchEntity.SEARCH_ENTITY_DEVICE})
        .subscribe((res: FleetPromotedKeysResponse) => {
          expect(res.filterKeys).toBeDefined();
          expect(res.groupByKeys).toBeDefined();
          done();
        });
    });
  });

  describe('getFleetColumnCatalog', () => {
    it('should return column catalog sections', (done) => {
      service
        .getFleetColumnCatalog({entity: SearchEntity.SEARCH_ENTITY_DEVICE})
        .subscribe((res: FleetColumnCatalogResponse) => {
          expect(res.sections).toBeDefined();
          expect(res.sections!.length).toBeGreaterThan(0);
          done();
        });
    });
  });

  describe('getFleetFilterKeyCatalog', () => {
    it('should return filter key catalog sections with applied flags', (done) => {
      service
        .getFleetFilterKeyCatalog({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          filters: [{key: 'field::status'}],
        })
        .subscribe((res: FleetFilterKeyCatalogResponse) => {
          expect(res.sections).toBeDefined();
          expect(res.sections!.length).toBeGreaterThan(0);
          const builtin = res.sections!.find(
            (s) => s.heading === 'Built-in fields',
          );
          expect(builtin).toBeDefined();
          const statusEntry = builtin!.entries!.find(
            (e) => e.key === 'field::status',
          );
          expect(statusEntry?.applied).toBeTrue();
          const modelEntry = builtin!.entries!.find(
            (e) => e.key === 'field::model',
          );
          expect(modelEntry?.applied).toBeFalse();
          done();
        });
    });

    it('should filter entries when search query is provided', (done) => {
      service
        .getFleetFilterKeyCatalog({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          query: 'battery',
        })
        .subscribe((res: FleetFilterKeyCatalogResponse) => {
          expect(res.sections).toBeDefined();
          expect(res.sections!.length).toBe(1);
          expect(res.sections![0].entries![0].key).toBe('dim::battery_level');
          expect(
            res.sections![0].entries![0].metadata?.canUseAdvanced,
          ).toBeTrue();
          expect(
            res.sections![0].entries![0].metadata?.canCompareInt,
          ).toBeTrue();
          done();
        });
    });
  });

  describe('getFleetGroupByKeyCatalog', () => {
    it('should return group-by key catalog sections with applied flags', (done) => {
      service
        .getFleetGroupByKeyCatalog({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          groupBy: ['field::status'],
        })
        .subscribe((res: FleetGroupByKeyCatalogResponse) => {
          expect(res.sections).toBeDefined();
          expect(res.sections!.length).toBeGreaterThan(0);
          const builtin = res.sections!.find(
            (s) => s.heading === 'Built-in fields',
          );
          expect(builtin).toBeDefined();
          const statusEntry = builtin!.entries!.find(
            (e) => e.key === 'field::status',
          );
          expect(statusEntry?.applied).toBeTrue();
          const modelEntry = builtin!.entries!.find(
            (e) => e.key === 'field::model',
          );
          expect(modelEntry?.applied).toBeFalse();
          done();
        });
    });

    it('should filter entries when search query is provided', (done) => {
      service
        .getFleetGroupByKeyCatalog({
          entity: SearchEntity.SEARCH_ENTITY_DEVICE,
          query: 'carrier',
        })
        .subscribe((res: FleetGroupByKeyCatalogResponse) => {
          expect(res.sections).toBeDefined();
          expect(res.sections!.length).toBe(1);
          expect(res.sections![0].entries![0].key).toBe('dim::carrier');
          done();
        });
    });
  });

  describe('getTjsSearchConfig', () => {
    it('should return defaultChips with Run As filter set to current user for tests', (done) => {
      service
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_TEST})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips).toBeDefined();
          expect(config.defaultChips!.length).toBe(1);
          const chip = config.defaultChips![0];
          expect(chip.pillKey).toBe('Run As');
          expect(chip.pillCondition).toBe('qiupingf');
          expect(chip.filter?.key).toBe('user');
          expect(chip.filter?.stringValue?.value).toBe('qiupingf');
          done();
        });
    });

    it('should return defaultChips with Run As filter set to current user for jobs', (done) => {
      service
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_JOB})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips).toBeDefined();
          expect(config.defaultChips!.length).toBe(1);
          const chip = config.defaultChips![0];
          expect(chip.pillKey).toBe('Run As');
          expect(chip.pillCondition).toBe('qiupingf');
          expect(chip.filter?.key).toBe('user');
          expect(chip.filter?.stringValue?.value).toBe('qiupingf');
          done();
        });
    });

    it('should return defaultChips with User filter set to current user for sessions', (done) => {
      service
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_SESSION})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips).toBeDefined();
          expect(config.defaultChips!.length).toBe(1);
          const chip = config.defaultChips![0];
          expect(chip.pillKey).toBe('User');
          expect(chip.pillCondition).toBe('qiupingf');
          expect(chip.filter?.key).toBe('user');
          expect(chip.filter?.stringValue?.value).toBe('qiupingf');
          done();
        });
    });
  });

  describe('searchTjs', () => {
    it('should filter tests by current user', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_TEST,
          filters: [{key: 'user', stringValue: {value: 'qiupingf'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(6);
          for (const row of res.rows!) {
            expect(row.cells?.[2]?.text?.value).toBe('qiupingf');
          }
          done();
        });
    });

    it('should filter jobs by current user', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'user', stringValue: {value: 'qiupingf'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(3);
          for (const row of res.rows!) {
            expect(row.cells?.[2]?.text?.value).toBe('qiupingf');
          }
          done();
        });
    });

    it('should filter sessions by current user', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_SESSION,
          filters: [{key: 'user', stringValue: {value: 'qiupingf'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(2);
          for (const row of res.rows!) {
            expect(row.cells?.[1]?.text?.value).toBe('qiupingf');
          }
          done();
        });
    });

    it('should filter by other user (dev_user)', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'user', stringValue: {value: 'dev_user'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(1);
          expect(res.rows![0].cells?.[2]?.text?.value).toBe('dev_user');
          done();
        });
    });

    it('should return all rows when no filter is provided', (done) => {
      service
        .searchTjs({entity: TjsEntity.TJS_ENTITY_JOB})
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(4);
          done();
        });
    });

    it('should filter by multiple criteria (user and status)', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [
            {key: 'user', stringValue: {value: 'qiupingf'}},
            {key: 'status', enumValues: {values: ['RUNNING']}},
          ],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(2);
          expect(res.rows![0].cells?.[2]?.text?.value).toBe('qiupingf');
          expect(res.rows![0].cells?.[3]?.status?.text).toBe('RUNNING');
          done();
        });
    });

    it('should filter by id matching cell link text', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'id', stringValue: {value: 'j_987'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBeGreaterThan(0);
          done();
        });
    });

    it('should fallback to row.id when column does not exist', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'test_id', stringValue: {value: 'job_1'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBeGreaterThan(0);
          done();
        });
    });

    it('should filter by devices / device_id / device', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'device_id', stringValue: {value: 'pixel'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          done();
        });
    });

    it('should filter by name matching name column or user column', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [{key: 'name', stringValue: {value: 'qiupingf'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBeGreaterThan(0);
          done();
        });
    });

    it('should return empty when name filter does not match', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [
            {key: 'name', stringValue: {value: 'nonexistent_test_xyz'}},
          ],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(0);
          done();
        });
    });

    it('should handle filter with empty filter key or empty string value as true', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [
            {key: ''},
            {key: 'name', stringValue: {value: ''}},
            {key: 'id', stringValue: {value: ''}},
            {key: 'user', stringValue: {value: ''}},
          ],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(4);
          done();
        });
    });

    it('should filter by namedValue in filter', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_TEST,
          filters: [
            {
              key: 'user',
              namedValue: {name: 'user', value: 'qiupingf'},
            },
          ],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(6);
          done();
        });
    });

    it('should pass through filter with non-matching column key', (done) => {
      service
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters: [
            {key: 'unknown_dimension_key', stringValue: {value: 'abc'}},
          ],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          done();
        });
    });
  });

  describe('getTjsSuggestions', () => {
    it('should return User and Result suggestions for TEST entity when input is empty', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_TEST,
          input: '',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(2);
          expect(res.items![0].applyFilter?.filter?.key).toBe('user');
          expect(res.items![0].applyFilter?.pillKey).toBe('Run As');
          expect(res.items![1].applyFilter?.filter?.key).toBe('result');
          expect(res.items![1].applyFilter?.filter?.enumValues?.values).toEqual(
            ['PASS'],
          );
          done();
        });
    });

    it('should return User and Status suggestions for JOB entity when input is empty', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_JOB,
          input: '',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(2);
          expect(res.items![0].applyFilter?.filter?.key).toBe('user');
          expect(res.items![0].applyFilter?.pillKey).toBe('Run As');
          expect(res.items![1].applyFilter?.filter?.key).toBe('status');
          expect(res.items![1].applyFilter?.filter?.enumValues?.values).toEqual(
            ['RUNNING'],
          );
          done();
        });
    });

    it('should return only User suggestion for SESSION entity when input is empty', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_SESSION,
          input: '',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(1);
          expect(res.items![0].applyFilter?.filter?.key).toBe('user');
          expect(res.items![0].applyFilter?.pillKey).toBe('User');
          done();
        });
    });

    it('should match user filter when input includes user', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_JOB,
          input: 'user',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          const userItem = res.items!.find(
            (i) => i.applyFilter?.filter?.key === 'user',
          );
          expect(userItem).toBeDefined();
          done();
        });
    });

    it('should match result filter for PASS, FAIL, ERROR', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_TEST,
          input: 'fail',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          const resultItem = res.items!.find(
            (i) => i.applyFilter?.filter?.key === 'result',
          );
          expect(resultItem).toBeDefined();
          expect(resultItem?.applyFilter?.filter?.enumValues?.values).toEqual([
            'FAIL',
          ]);
          done();
        });
    });

    it('should match status filter for RUNNING, DONE', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_JOB,
          input: 'running',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          const statusItem = res.items!.find(
            (i) => i.applyFilter?.filter?.key === 'status',
          );
          expect(statusItem).toBeDefined();
          expect(statusItem?.applyFilter?.filter?.enumValues?.values).toEqual([
            'RUNNING',
          ]);
          done();
        });
    });

    it('should fallback to name filter when input matches no known values', (done) => {
      service
        .getTjsSuggestions({
          entity: TjsEntity.TJS_ENTITY_TEST,
          input: 'my_unique_test_suite_123',
        })
        .subscribe((res: TjsSuggestionResponse) => {
          expect(res.items).toBeDefined();
          expect(res.items!.length).toBe(1);
          expect(res.items![0].applyFilter?.filter?.key).toBe('name');
          expect(res.items![0].applyFilter?.filter?.stringValue?.value).toBe(
            'my_unique_test_suite_123',
          );
          done();
        });
    });
  });

  describe('resolveTjsChips', () => {
    it('should resolve stringValue, enumValues, namedValue, and timeRange chips', (done) => {
      const filters: TjsFilter[] = [
        {key: 'user', stringValue: {value: 'qiupingf'}},
        {key: 'status', enumValues: {values: ['RUNNING', 'DONE']}},
        {
          key: 'custom',
          namedValue: {name: 'tag', value: 'smoke'},
        },
        {
          key: 'create_time',
          timeRange: {from: '2026-01-01', to: '2026-01-02'},
        },
      ];

      service
        .resolveTjsChips({filters})
        .subscribe((res: TjsResolveChipsResponse) => {
          expect(res.chips).toBeDefined();
          expect(res.chips!.length).toBe(4);

          expect(res.chips![0].pillKey).toBe('Run As');
          expect(res.chips![0].pillCondition).toBe('qiupingf');

          expect(res.chips![1].pillKey).toBe('Status');
          expect(res.chips![1].pillCondition).toBe('RUNNING, DONE');

          expect(res.chips![2].pillKey).toBe('Custom');
          expect(res.chips![2].pillCondition).toBe('tag:smoke');

          expect(res.chips![3].pillKey).toBe('Create Time');
          expect(res.chips![3].pillCondition).toBe('2026-01-01 ~ 2026-01-02');
          done();
        });
    });

    it('should handle empty filters', (done) => {
      service.resolveTjsChips({}).subscribe((res: TjsResolveChipsResponse) => {
        expect(res.chips).toEqual([]);
        done();
      });
    });

    it('should resolve user and id labels for session entity', (done) => {
      const filters: TjsFilter[] = [
        {key: 'user', stringValue: {value: 'qiupingf'}},
        {key: 'id', stringValue: {value: 'abc-123'}},
      ];

      service
        .resolveTjsChips({
          entity: TjsEntity.TJS_ENTITY_SESSION,
          filters,
        })
        .subscribe((res: TjsResolveChipsResponse) => {
          expect(res.chips![0].pillKey).toBe('User');
          expect(res.chips![1].pillKey).toBe('Session ID');
          done();
        });
    });

    it('should resolve user and id labels for job entity', (done) => {
      const filters: TjsFilter[] = [
        {key: 'user', stringValue: {value: 'qiupingf'}},
        {key: 'id', stringValue: {value: 'abc-123'}},
      ];

      service
        .resolveTjsChips({
          entity: TjsEntity.TJS_ENTITY_JOB,
          filters,
        })
        .subscribe((res: TjsResolveChipsResponse) => {
          expect(res.chips![0].pillKey).toBe('Run As');
          expect(res.chips![1].pillKey).toBe('Job ID');
          done();
        });
    });
  });

  describe('custom user via APP_DATA', () => {
    let customService: FakeSearchService;

    beforeEach(() => {
      TestBed.resetTestingModule();
      TestBed.configureTestingModule({
        providers: [
          {provide: APP_DATA, useValue: {email: 'custom_user@google.com'}},
          {provide: SEARCH_SERVICE, useClass: FakeSearchService},
        ],
      });
      customService = TestBed.inject(SEARCH_SERVICE) as FakeSearchService;
    });

    it('should use custom user in getTjsSearchConfig', (done) => {
      customService
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_TEST})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips![0].pillCondition).toBe('custom_user');
          expect(config.defaultChips![0].filter?.stringValue?.value).toBe(
            'custom_user',
          );
          done();
        });
    });

    it('should map mock rows and filter by custom user', (done) => {
      customService
        .searchTjs({
          entity: TjsEntity.TJS_ENTITY_TEST,
          filters: [{key: 'user', stringValue: {value: 'custom_user'}}],
        })
        .subscribe((res: TjsSearchResponse) => {
          expect(res.rows).toBeDefined();
          expect(res.rows!.length).toBe(6);
          for (const row of res.rows!) {
            expect(row.cells?.[2]?.text?.value).toBe('custom_user');
          }
          done();
        });
    });
  });

  describe('default user with tianch dev placeholder in APP_DATA', () => {
    let devPlaceholderService: FakeSearchService;

    beforeEach(() => {
      TestBed.resetTestingModule();
      TestBed.configureTestingModule({
        providers: [
          {provide: APP_DATA, useValue: {email: 'tianch@google.com'}},
          {provide: SEARCH_SERVICE, useClass: FakeSearchService},
        ],
      });
      devPlaceholderService = TestBed.inject(
        SEARCH_SERVICE,
      ) as FakeSearchService;
    });

    it('should default to qiupingf even when dev placeholder is present', (done) => {
      devPlaceholderService
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_TEST})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips![0].pillCondition).toBe('qiupingf');
          expect(config.defaultChips![0].filter?.stringValue?.value).toBe(
            'qiupingf',
          );
          done();
        });
    });
  });

  describe('default user without APP_DATA injection', () => {
    let defaultService: FakeSearchService;

    beforeEach(() => {
      TestBed.resetTestingModule();
      TestBed.configureTestingModule({
        providers: [{provide: SEARCH_SERVICE, useClass: FakeSearchService}],
      });
      defaultService = TestBed.inject(SEARCH_SERVICE) as FakeSearchService;
    });

    it('should default to qiupingf from getAppData', (done) => {
      defaultService
        .getTjsSearchConfig({entity: TjsEntity.TJS_ENTITY_TEST})
        .subscribe((config: TjsSearchConfig) => {
          expect(config.defaultChips![0].pillCondition).toBe('qiupingf');
          expect(config.defaultChips![0].filter?.stringValue?.value).toBe(
            'qiupingf',
          );
          done();
        });
    });
  });

  describe('resolveAllSiteQuery', () => {
    beforeEach(() => {
      // Default: never fail (key absent => 0%).
      localStorage.removeItem(FAKE_FAILURE_RATE_STORAGE_KEY);
    });

    afterEach(() => {
      localStorage.removeItem(FAKE_FAILURE_RATE_STORAGE_KEY);
    });

    it('should resolve a unique 1-hit device ID that exists in MOCK_DEVICE_SCENARIOS and MOCK_HOST_SCENARIOS', (done) => {
      service
        .resolveAllSiteQuery({query: 'device-id-for-1-hit-1', anyId: {}})
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches?.length).toBe(1);
          const deviceMatch = res.matches?.[0].device;
          expect(deviceMatch?.deviceId).toBe('device-id-for-1-hit-1');
          expect(deviceMatch?.hostName).toBe('host-for-1-hit-1.example.com');
          expect(
            MOCK_DEVICE_SCENARIOS.some((s) => s.id === deviceMatch?.deviceId),
          ).toBeTrue();
          expect(
            MOCK_HOST_SCENARIOS.some(
              (h) =>
                h.hostName === deviceMatch?.hostName && !!h.factory(0).overview,
            ),
          ).toBeTrue();
          done();
        });
    });

    it('should return empty matches for an unknown identifier (404)', (done) => {
      service
        .resolveAllSiteQuery({query: 'nonexistent_id_xyz_999', anyId: {}})
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches).toEqual([]);
          done();
        });
    });

    it('should resolve ambiguous device ID across multiple hosts with valid device and host detail scenarios', (done) => {
      service
        .resolveAllSiteQuery({query: 'device-id-for-ambiguous-1', anyId: {}})
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches?.length).toBe(3);
          expect(res.matches?.every((m) => !!m.device)).toBeTrue();
          for (const match of res.matches || []) {
            expect(
              MOCK_DEVICE_SCENARIOS.some(
                (s) => s.id === match.device?.deviceId,
              ),
            ).toBeTrue();
            expect(
              MOCK_HOST_SCENARIOS.some(
                (h) =>
                  h.hostName === match.device?.hostName &&
                  !!h.factory(0).overview,
              ),
            ).toBeTrue();
          }
          done();
        });
    });

    it('should resolve ambiguous identifier matching both a Device and a Host with valid detail scenarios', (done) => {
      service
        .resolveAllSiteQuery({query: 'host-name-for-ambiguous-1', anyId: {}})
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches?.length).toBe(2);
          expect(res.matches?.[0].device?.deviceId).toBe(
            'host-name-for-ambiguous-1',
          );
          expect(res.matches?.[1].host?.hostName).toBe(
            'host-name-for-ambiguous-1.example.com',
          );
          expect(
            MOCK_DEVICE_SCENARIOS.some(
              (s) => s.id === 'host-name-for-ambiguous-1',
            ),
          ).toBeTrue();
          expect(
            MOCK_HOST_SCENARIOS.some(
              (h) =>
                h.hostName === 'host-name-for-ambiguous-1.example.com' &&
                !!h.factory(0).overview,
            ),
          ).toBeTrue();
          done();
        });
    });

    it('should filter by idType when narrowed to a specific identifier scope', (done) => {
      service
        .resolveAllSiteQuery({
          query: 'host-name-for-ambiguous-1',
          idType: AllSiteIdType.ID_TYPE_HOST_NAME,
        })
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches?.length).toBe(1);
          expect(res.matches?.[0].host?.hostName).toBe(
            'host-name-for-ambiguous-1.example.com',
          );
          done();
        });
    });

    it('should resolve ambiguous ID across Test, Job, and Session with valid detail scenarios', (done) => {
      service
        .resolveAllSiteQuery({
          query: 'tjs-id-for-ambiguous-1',
          anyId: {},
        })
        .subscribe((res: ResolveAllSiteQueryResponse) => {
          expect(res.matches?.length).toBe(3);
          const testMatch = res.matches?.[0].test;
          const jobMatch = res.matches?.[1].job;
          const sessionMatch = res.matches?.[2].session;
          expect(testMatch?.testId).toBe('tjs-id-for-ambiguous-1');
          expect(jobMatch?.jobId).toBe('tjs-id-for-ambiguous-1');
          expect(sessionMatch?.sessionId).toBe('tjs-id-for-ambiguous-1');
          expect(
            MOCK_TEST_SCENARIOS.some((s) => s.id === testMatch?.testId),
          ).toBeTrue();
          expect(
            MOCK_JOB_SCENARIOS.some(
              (s) =>
                s.id === testMatch?.jobId || s.overview.id === testMatch?.jobId,
            ),
          ).toBeTrue();
          expect(
            MOCK_JOB_SCENARIOS.some(
              (s) =>
                s.id === jobMatch?.jobId || s.overview.id === jobMatch?.jobId,
            ),
          ).toBeTrue();
          expect(
            MOCK_SESSION_SCENARIOS.some(
              (s) =>
                s.id === sessionMatch?.sessionId ||
                s.overview.id === sessionMatch?.sessionId,
            ),
          ).toBeTrue();
          done();
        });
    });

    it('should never fail by default even when Math.random() would be low', (done) => {
      spyOn(Math, 'random').and.returnValue(0);
      service
        .resolveAllSiteQuery({query: 'device-id-for-1-hit-1', anyId: {}})
        .subscribe({
          next: (res: ResolveAllSiteQueryResponse) => {
            expect(res.matches?.length).toBe(1);
            done();
          },
          error: () => {
            fail('Expected no simulated error when failure rate is unset');
          },
        });
    });

    it('should fail with a simulated error when the failure rate is 100%', (done) => {
      localStorage.setItem(FAKE_FAILURE_RATE_STORAGE_KEY, '100');
      service
        .resolveAllSiteQuery({query: 'device-id-for-1-hit-1', anyId: {}})
        .subscribe({
          next: () => {
            fail('Expected resolveAllSiteQuery to fail with simulated error');
          },
          error: (err: Error) => {
            expect(err.message).toContain(
              'Simulated backend error while resolving query',
            );
            done();
          },
        });
    });

    it('should honour a partial failure rate (fails when Math.random()*100 < rate)', (done) => {
      localStorage.setItem(FAKE_FAILURE_RATE_STORAGE_KEY, '20');
      const randomSpy = spyOn(Math, 'random').and.returnValue(0.1);
      service
        .resolveAllSiteQuery({query: 'device-id-for-1-hit-1', anyId: {}})
        .subscribe({
          next: () => {
            fail('Expected failure at random=0.1 with rate=20');
          },
          error: () => {
            randomSpy.and.returnValue(0.5);
            service
              .resolveAllSiteQuery({query: 'device-id-for-1-hit-1', anyId: {}})
              .subscribe({
                next: (res: ResolveAllSiteQueryResponse) => {
                  expect(res.matches?.length).toBe(1);
                  done();
                },
                error: () => {
                  fail('Expected success at random=0.5 with rate=20');
                },
              });
          },
        });
    });
  });
});
