import {GetHostDeviceSummariesResponse} from '../../models/host_overview';

import {FakeHostService} from './fake_host_service';

describe('FakeHostService', () => {
  /** Returns the device list of the host. The fake answers after a delay. */
  function deviceList(
    service: FakeHostService,
    hostName: string,
  ): GetHostDeviceSummariesResponse {
    let response: GetHostDeviceSummariesResponse | undefined;
    service.getHostDeviceSummaries(hostName).subscribe((value) => {
      response = value;
    });
    jasmine.clock().tick(1000);
    return response!;
  }

  function deviceIds(response: GetHostDeviceSummariesResponse): string[] {
    return response.deviceSummaries.map((device) => device.id);
  }

  beforeEach(() => {
    jasmine.clock().install();
  });

  afterEach(() => {
    jasmine.clock().uninstall();
  });

  describe('getHostDeviceSummaries', () => {
    it('returns the health breakdown of the listed devices', () => {
      const response = deviceList(
        new FakeHostService(),
        'host-a-1.example.com',
      );

      expect(response.deviceSummaries.length).toBe(7);
      expect(response.healthBreakdown).toEqual({
        total: 7,
        buckets: [
          {
            title: 'In Service',
            count: 3,
            uiState: 'HEALTHY',
            percent: (3 * 100) / 7,
            statusBreakdown: [
              {status: 'IDLE', count: 2},
              {status: 'BUSY', count: 1},
            ],
          },
          {
            title: 'In Auto Recovery',
            count: 1,
            uiState: 'RECOVERING',
            percent: 100 / 7,
            statusBreakdown: [{status: 'BUSY', count: 1}],
          },
          {
            title: 'Needs Manual Repair',
            count: 3,
            uiState: 'ERROR',
            percent: (3 * 100) / 7,
            statusBreakdown: [
              {status: 'IDLE', count: 1},
              {status: 'MISSING', count: 1},
              {status: 'FAILED', count: 1},
            ],
          },
        ],
      });
    });

    it('returns an empty breakdown for a host without devices', () => {
      const response = deviceList(
        new FakeHostService(),
        'host-no-config.example.com',
      );

      expect(response.deviceSummaries).toEqual([]);
      expect(response.healthBreakdown).toEqual({total: 0, buckets: []});
    });
  });

  describe('decommissionMissingDevices', () => {
    const hostName = 'decommission-test-host.prod.example.com';

    function removeTwoDevices(service: FakeHostService) {
      service
        .decommissionMissingDevices(hostName, [
          'MISSING-DEV-1',
          'MISSING-DEV-2',
        ])
        .subscribe();
      jasmine.clock().tick(1000);
    }

    it('leaves the removed devices out of later device lists', () => {
      const service = new FakeHostService();

      removeTwoDevices(service);

      const response = deviceList(service, hostName);
      expect(deviceIds(response)).toEqual(['MISSING-DEV-3', 'ACTIVE-DEV-4']);
      expect(response.healthBreakdown?.total).toBe(2);
    });

    it('keeps the removal in the service instance, not in the mock data', () => {
      removeTwoDevices(new FakeHostService());

      const response = deviceList(new FakeHostService(), hostName);
      expect(deviceIds(response)).toEqual([
        'MISSING-DEV-1',
        'MISSING-DEV-2',
        'MISSING-DEV-3',
        'ACTIVE-DEV-4',
      ]);
      expect(response.healthBreakdown?.total).toBe(4);
    });
  });
});
