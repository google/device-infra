import {of, Subject, throwError} from 'rxjs';

import {
  BatchConfigChangeGroup,
  BatchUpdateDeviceConfigsResponse,
  DeviceTarget,
} from '../../../core/models/device_config_models';
import {BatchUpdateHostConfigsResponse} from '../../../core/models/host_config_models';
import {getDeviceKey} from '../../../shared/utils/device_target_utils';

import {
  chunkDeviceTargets,
  chunkHostNames,
  getAllGroupTargetKeys,
  getSelectedDeviceTargets,
  getSelectedHostNames,
  runChunkedDeviceApply,
  runChunkedHostApply,
} from './bulk_v2_apply';

const DEV_1: DeviceTarget = {deviceId: 'd1', hostName: 'h1'};
const DEV_2: DeviceTarget = {deviceId: 'd2', hostName: 'h1'};
const DEV_1_H2: DeviceTarget = {deviceId: 'd1', hostName: 'h2'};

describe('bulk_v2_apply', () => {
  it('keeps duplicate device IDs in the same chunk and slices host names', () => {
    expect(chunkDeviceTargets([DEV_2, DEV_1, DEV_1_H2], 2)).toEqual([
      [DEV_2],
      [DEV_1, DEV_1_H2],
    ]);
    expect(chunkHostNames(['h1', 'h2', 'h3'], 2)).toEqual([
      ['h1', 'h2'],
      ['h3'],
    ]);
  });

  it('applies device chunks sequentially, tracks progress, and matches retryable targets', async () => {
    const dev3: DeviceTarget = {deviceId: 'd3', hostName: 'h3'};
    const dev4: DeviceTarget = {deviceId: 'd4', hostName: 'h4'};
    const first$ = new Subject<BatchUpdateDeviceConfigsResponse>();
    const calls: DeviceTarget[][] = [];
    const progress: Array<[number, number]> = [];

    const promise = runChunkedDeviceApply({
      targets: [DEV_1, DEV_1_H2, DEV_2, dev3, dev4],
      chunkSize: 2,
      onProgress: (done, total) => progress.push([done, total]),
      send: (chunk) => {
        calls.push(chunk);
        if (calls.length === 1) return first$;
        if (calls.length === 2) {
          return of({
            updatedCount: 1,
            failures: [
              {
                device: DEV_2,
                error: {code: 'PERMISSION_DENIED', message: 'Not an owner'},
                retryable: false,
              },
              {
                device: dev3,
                error: {code: 'UNKNOWN', message: ''},
                retryable: true,
              },
            ],
          });
        }
        return throwError(() => new Error('RPC timeout'));
      },
    });

    expect(calls.length).toBe(1);
    first$.next({
      updatedCount: 0,
      failures: [
        {
          device: {deviceId: 'd1'},
          error: {code: 'UNKNOWN', message: 'Busy'},
          retryable: true,
        },
      ],
    });
    first$.complete();

    const result = await promise;
    expect(progress).toEqual([
      [2, 5],
      [4, 5],
      [5, 5],
    ]);
    expect(result).toEqual({
      updatedCount: 1,
      unsureCount: 1,
      failures: [
        {id: 'd1', reason: 'Busy'},
        {id: 'd2', hostName: 'h1', reason: 'Not an owner'},
        {id: 'd3', hostName: 'h3', reason: 'The update was rejected'},
      ],
      retryTargets: [DEV_1, DEV_1_H2, dev3, dev4],
    });
  });

  it('stops sending remaining chunks and suppresses progress when cancelled', async () => {
    let deviceCancelled = false;
    const deviceCalls: string[][] = [];
    const deviceProgress = jasmine.createSpy<(done: number, total: number) => void>(
      'deviceProgress',
    );
    let hostCancelled = false;
    const hostCalls: string[][] = [];
    const hostProgress = jasmine.createSpy<(done: number, total: number) => void>(
      'hostProgress',
    );

    await runChunkedDeviceApply({
      targets: [DEV_1, DEV_2],
      chunkSize: 1,
      isCancelled: () => deviceCancelled,
      onProgress: deviceProgress,
      send: (chunk) => {
        deviceCalls.push(chunk.map((device) => device.deviceId));
        deviceCancelled = true;
        return of({updatedCount: 1});
      },
    });
    await runChunkedHostApply({
      hostNames: ['h1', 'h2'],
      chunkSize: 1,
      isCancelled: () => hostCancelled,
      onProgress: hostProgress,
      send: (chunk) => {
        hostCalls.push(chunk);
        hostCancelled = true;
        return of({updatedCount: 1});
      },
    });

    expect(deviceCalls).toEqual([['d1']]);
    expect(deviceProgress).not.toHaveBeenCalled();
    expect(hostCalls).toEqual([['h1']]);
    expect(hostProgress).not.toHaveBeenCalled();
  });

  it('aggregates host apply results and caps per-device Wi-Fi targets at 1,000', async () => {
    const batchA = Array.from({length: 700}, (_, i) => ({
      deviceId: `a-${i}`,
      hostName: 'h1',
    }));
    const batchB = Array.from({length: 500}, (_, i) => ({
      deviceId: `b-${i}`,
      hostName: 'h2',
    }));
    const responses: BatchUpdateHostConfigsResponse[] = [
      {
        updatedCount: 1,
        perDeviceWifiDeviceCount: 700,
        perDeviceWifiTargets: batchA,
        failures: [
          {
            hostName: 'h1',
            error: {code: 'UNKNOWN', message: 'Transient'},
            retryable: true,
          },
        ],
      },
      {
        updatedCount: 1,
        perDeviceWifiDeviceCount: 500,
        perDeviceWifiTargets: batchB,
      },
    ];
    let index = 0;

    const result = await runChunkedHostApply({
      hostNames: ['h1', 'h2', 'h3'],
      chunkSize: 1,
      send: () => {
        const current = responses[index++];
        return current ? of(current) : throwError(() => new Error('down'));
      },
    });

    expect(result.updatedCount).toBe(2);
    expect(result.unsureCount).toBe(1);
    expect(result.failures).toEqual([{id: 'h1', reason: 'Transient'}]);
    expect(result.retryHostNames).toEqual(['h1', 'h3']);
    expect(result.perDeviceWifiDeviceCount).toBe(1200);
    expect(result.perDeviceWifiTargets.length).toBe(1000);
  });

  it('collects all and selected device and host targets', () => {
    const devGroups: BatchConfigChangeGroup[] = [{devices: [DEV_1, DEV_2]}];

    expect(getAllGroupTargetKeys(devGroups).size).toBe(2);
    expect(
      getSelectedDeviceTargets(devGroups, new Set([getDeviceKey(DEV_2)])),
    ).toEqual([DEV_2]);
    expect(
      getSelectedHostNames(
        [{devices: [], hostNames: ['h1', 'h2']}],
        new Set(['h2']),
      ),
    ).toEqual(['h2']);
  });
});
