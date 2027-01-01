import {
  BatchPreflightLabServerReleaseResponse,
  BatchReleaseLabServersResponse,
} from '../../models/host_action';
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

  describe('batch Lab Server release', () => {
    it('returns candidate versions and deduplicated mixed-state hosts for preflight', () => {
      const service = new FakeHostService();
      let response: BatchPreflightLabServerReleaseResponse | undefined;

      service
        .batchPreflightLabServerRelease({
          hostNames: [
            ' sat-1.example.com ',
            'sat-1.example.com',
            'denied-1.example.com',
            'core-1.example.com',
            '  ',
          ],
        })
        .subscribe((value) => {
          response = value;
        });
      jasmine.clock().tick(300);

      expect(response?.enabled).toBeTrue();
      expect(response?.releaseConfigs.map((cfg) => cfg.version)).toEqual([
        '4.395.0',
        '4.394.0',
        '4.393.0',
        '9.99.9',
      ]);
      expect(response?.hosts.map((host) => host.hostName)).toEqual([
        'sat-1.example.com',
        'denied-1.example.com',
        'core-1.example.com',
      ]);
      expect(response?.hosts[1]).toEqual(
        jasmine.objectContaining({
          labType: '',
          currentVersion: '',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
        }),
      );
      expect(response?.hosts[2].eligibilityStatus).toBe(
        'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
      );
    });

    it('returns disabled preflight for a non-self universe and rejects over 200 hosts', () => {
      const service = new FakeHostService();
      const overCap = Array.from(
        {length: 201},
        (_, i) => `host-${i}.example.com`,
      );
      let disabled: BatchPreflightLabServerReleaseResponse | undefined;
      let error: unknown;

      service
        .batchPreflightLabServerRelease({
          hostNames: ['sat-1.example.com'],
          universe: 'ats',
        })
        .subscribe((value) => {
          disabled = value;
        });
      service
        .batchPreflightLabServerRelease({hostNames: overCap})
        .subscribe({error: (err) => (error = err)});
      jasmine.clock().tick(300);

      expect(disabled).toEqual({enabled: false, releaseConfigs: [], hosts: []});
      expect(error).toBeInstanceOf(Error);
      expect((error as Error).message).toContain('200');
    });

    it('returns an example tracking URL for batchReleaseLabServers', () => {
      const service = new FakeHostService();
      let response: BatchReleaseLabServersResponse | undefined;

      service
        .batchReleaseLabServers({
          hostNames: ['sat-1.example.com'],
          version: '4.395.0',
        })
        .subscribe((value) => {
          response = value;
        });
      jasmine.clock().tick(500);

      expect(response).toEqual({
        trackingUrl:
          'https://rollouts.corp.example.com/rollouts/prodchange-rollout/batch%2F123%2Frrui',
      });
    });
  });
});
