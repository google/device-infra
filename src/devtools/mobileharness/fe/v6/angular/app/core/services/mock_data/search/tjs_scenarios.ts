import {
  Indicator,
  TjsResolveChipsResponse,
  TjsSearchConfig,
  TjsSearchResponse,
  TjsSuggestion,
  TjsSuggestionResponse,
} from '../../../../core/models/search';

/** Mock page-load configuration for test search page. */
export const MOCK_TJS_SEARCH_CONFIG_TEST: TjsSearchConfig = {
  entityLabel: 'Tests',
  defaultChips: [
    {
      pillKey: 'Run As',
      pillCondition: 'qiupingf',
      keyDisplayName: 'Run As',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  ],
  promotedKeys: [
    {
      key: 'test_id',
      displayName: 'Test ID',
      textInput: {placeholder: 'Full test id'},
    },
    {
      key: 'job_id',
      displayName: 'Job ID',
      textInput: {placeholder: 'Full job id'},
    },
    {
      key: 'name',
      displayName: 'Name',
      textInput: {placeholder: 'Test name contains…'},
    },
    {
      key: 'user',
      displayName: 'Run As',
      textInput: {placeholder: 'Exact username'},
    },
    {
      key: 'device_id',
      displayName: 'Device ID',
      textInput: {placeholder: 'Exact device id'},
    },
    {
      key: 'host_name',
      displayName: 'Host name',
      textInput: {placeholder: 'Host name contains…'},
    },
    {
      key: 'status',
      displayName: 'Status',
      enumPicker: {
        options: [
          {value: 'NEW', label: 'NEW'},
          {value: 'ASSIGNED', label: 'ASSIGNED'},
          {value: 'RUNNING', label: 'RUNNING'},
          {value: 'DONE', label: 'DONE'},
          {value: 'SUSPENDED', label: 'SUSPENDED'},
        ],
        multiSelect: true,
      },
    },
    {
      key: 'result',
      displayName: 'Result',
      enumPicker: {
        options: [
          {value: 'PASS', label: 'PASS'},
          {value: 'FAIL', label: 'FAIL'},
          {value: 'ERROR', label: 'ERROR'},
          {value: 'TIMEOUT', label: 'TIMEOUT'},
          {value: 'ABORT', label: 'ABORT'},
          {value: 'SKIP', label: 'SKIP'},
          {value: 'UNKNOWN', label: 'UNKNOWN'},
        ],
        multiSelect: true,
      },
    },
    {
      key: 'property',
      displayName: 'Actual user',
      textInput: {placeholder: 'Exact actual user'},
    },
    {
      key: 'property',
      displayName: 'Property',
      namedPair: {
        namePlaceholder: 'Property name',
        valuePlaceholder: 'Property value',
      },
    },
    {
      key: 'create_time',
      displayName: 'Create Time',
      timeRange: {},
    },
  ],
};

/** Mock page-load configuration for job search page. */
export const MOCK_TJS_SEARCH_CONFIG_JOB: TjsSearchConfig = {
  entityLabel: 'Jobs',
  defaultChips: [
    {
      pillKey: 'Run As',
      pillCondition: 'qiupingf',
      keyDisplayName: 'Run As',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  ],
  promotedKeys: [
    {
      key: 'id',
      displayName: 'Job ID',
      textInput: {placeholder: 'Full job id'},
    },
    {
      key: 'name',
      displayName: 'Name',
      textInput: {placeholder: 'Job name contains…'},
    },
    {
      key: 'user',
      displayName: 'Run As',
      textInput: {placeholder: 'Exact username'},
    },
    {
      key: 'device',
      displayName: 'Device',
      textInput: {placeholder: 'Device type'},
    },
    {
      key: 'driver',
      displayName: 'Driver',
      textInput: {placeholder: 'Driver'},
    },
    {
      key: 'decorator',
      displayName: 'Decorator',
      textInput: {placeholder: 'Decorator'},
    },
    {
      key: 'status',
      displayName: 'Status',
      enumPicker: {
        options: [
          {value: 'NEW', label: 'NEW'},
          {value: 'ASSIGNED', label: 'ASSIGNED'},
          {value: 'RUNNING', label: 'RUNNING'},
          {value: 'DONE', label: 'DONE'},
          {value: 'SUSPENDED', label: 'SUSPENDED'},
        ],
        multiSelect: true,
      },
    },
    {
      key: 'result',
      displayName: 'Result',
      enumPicker: {
        options: [
          {value: 'PASS', label: 'PASS'},
          {value: 'FAIL', label: 'FAIL'},
          {value: 'ERROR', label: 'ERROR'},
          {value: 'TIMEOUT', label: 'TIMEOUT'},
          {value: 'ABORT', label: 'ABORT'},
          {value: 'SKIP', label: 'SKIP'},
          {value: 'UNKNOWN', label: 'UNKNOWN'},
        ],
        multiSelect: true,
      },
    },
    {
      key: 'dimension',
      displayName: 'Dimension',
      namedPair: {
        namePlaceholder: 'Dimension name',
        valuePlaceholder: 'Value',
      },
    },
    {
      key: 'property',
      displayName: 'Actual user',
      textInput: {placeholder: 'Exact actual user'},
    },
    {
      key: 'property',
      displayName: 'Property',
      namedPair: {
        namePlaceholder: 'Property name',
        valuePlaceholder: 'Property value',
      },
    },
    {
      key: 'create_time',
      displayName: 'Create Time',
      timeRange: {},
    },
  ],
};

/** Mock page-load configuration for session search page. */
export const MOCK_TJS_SEARCH_CONFIG_SESSION: TjsSearchConfig = {
  entityLabel: 'Sessions',
  defaultChips: [
    {
      pillKey: 'User',
      pillCondition: 'qiupingf',
      keyDisplayName: 'User',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  ],
  promotedKeys: [
    {
      key: 'id',
      displayName: 'Session ID',
      textInput: {placeholder: 'Full session id'},
    },
    {
      key: 'user',
      displayName: 'User',
      textInput: {placeholder: 'Exact username'},
    },
    {
      key: 'client',
      displayName: 'Client',
      textInput: {placeholder: 'Exact client'},
    },
    {
      key: 'label',
      displayName: 'Label',
      textInput: {placeholder: 'Exact label'},
    },
  ],
};

/** Mock test search response (100% compliant with search_common.proto). */
export const MOCK_TJS_SEARCH_RESPONSE_TEST: TjsSearchResponse = {
  columns: [
    {key: 'test_id', displayName: 'Test ID'},
    {key: 'name', displayName: 'Test name'},
    {key: 'user', displayName: 'Run As'},
    {key: 'actual_user', displayName: 'Actual user'},
    {key: 'status', displayName: 'Status'},
    {key: 'result', displayName: 'Result'},
    {key: 'start_time', displayName: 'Start time'},
    {key: 'duration', displayName: 'Duration'},
    {key: 'host_name', displayName: 'Lab (host)'},
    {key: 'devices', displayName: 'Devices'},
  ],
  rows: [
    {
      id: 'test-live-wrap-demo',
      cells: [
        {
          link: {
            text: 'test-live-wrap-demo',
            target: {
              test: {
                testId: 'test-live-wrap-demo',
                jobId: 'job-live-log-demo',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.example.mobileharness.LiveWrappedScrollTest#testContinuousWrappedAndStayAtBottom',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {status: {text: 'UNKNOWN', indicator: Indicator.INDICATOR_NEUTRAL}},
        {text: {value: '1785826210000'}},
        {text: {value: '15000'}},
        {text: {value: 'host-for-1-hit-1.example.com'}},
        {
          multiLink: {
            entries: [
              {
                text: '18261FDF6003KC',
                target: {device: {id: '18261FDF6003KC'}},
              },
            ],
          },
        },
      ],
    },
    {
      id: 'test-live-reset-demo',
      cells: [
        {
          link: {
            text: 'test-live-reset-demo',
            target: {
              test: {
                testId: 'test-live-reset-demo',
                jobId: 'job-live-log-demo',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.example.mobileharness.LiveWrappedScrollTest#testResetWithSameBanner',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {status: {text: 'UNKNOWN', indicator: Indicator.INDICATOR_NEUTRAL}},
        {text: {value: '1785826209000'}},
        {text: {value: '8000'}},
        {text: {value: 'host-for-1-hit-1.example.com'}},
        {
          multiLink: {
            entries: [
              {
                text: '18261FDF6003KC',
                target: {device: {id: '18261FDF6003KC'}},
              },
            ],
          },
        },
      ],
    },
    {
      id: 'test-single-line-resize-demo',
      cells: [
        {
          link: {
            text: 'test-single-line-resize-demo',
            target: {
              test: {
                testId: 'test-single-line-resize-demo',
                jobId: 'job-live-log-demo',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.example.mobileharness.LiveWrappedScrollTest#testSingleLineJsonResize',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {status: {text: 'PASS', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1785826208000'}},
        {text: {value: '9000'}},
        {text: {value: 'host-for-1-hit-1.example.com'}},
        {
          multiLink: {
            entries: [
              {
                text: '18261FDF6003KC',
                target: {device: {id: '18261FDF6003KC'}},
              },
            ],
          },
        },
      ],
    },
    {
      id: 'baf01a94-f625-4d65-9f3d-938d30e5f6f8',
      cells: [
        {
          link: {
            text: 'baf01a94-f625-4d65-9f3d-938d30e5f6f8',
            target: {
              test: {
                testId: 'baf01a94-f625-4d65-9f3d-938d30e5f6f8',
                jobId: 'j_987654',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.google.codelab.mobileharness.android.hellomobileharness.HelloMobileHarnessTest#addStatsToSponge',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {status: {text: 'PASS', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1785826199655'}},
        {text: {value: '32358'}},
        {text: {value: 'mt08-dm02.atl14.mtaas.google.com'}},
        {
          multiLink: {
            entries: [
              {
                text: '18261FDF6003KC',
                target: {device: {id: '18261FDF6003KC'}},
              },
              {
                text: '98888FDF6005AB',
                target: {device: {id: '98888FDF6005AB'}},
              },
            ],
          },
        },
      ],
    },
    {
      id: 'b6a4e952-5a5c-4728-875f-322bfce27bc8',
      cells: [
        {
          link: {
            text: 'b6a4e952-5a5c-4728-875f-322bfce27bc8',
            target: {
              test: {
                testId: 'b6a4e952-5a5c-4728-875f-322bfce27bc8',
                jobId: 'j_987654',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.google.codelab.mobileharness.android.hellomobileharness.HelloMobileHarnessTest#plusOneButton',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {status: {text: 'PASS', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1785826199666'}},
        {text: {value: '49537'}},
        {text: {value: 'mt208-dm01.atl14.mtaas.google.com'}},
        {chips: {values: ['18271FDF600EZ0']}},
      ],
    },
    {
      id: 'a1b2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c',
      cells: [
        {
          link: {
            text: 'a1b2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c',
            target: {
              test: {
                testId: 'a1b2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c',
                jobId: 'j_987654',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.google.codelab.mobileharness.android.hellomobileharness.HelloMobileHarnessTest#loginFlow',
          },
        },
        {text: {value: 'qiupingf'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {status: {text: 'UNKNOWN', indicator: Indicator.INDICATOR_NEUTRAL}},
        {text: {value: '1785826200100'}},
        {text: {value: '12000'}},
        {text: {value: 'mt08-dm02.atl14.mtaas.google.com'}},
        {chips: {values: ['18261FDF6003KC']}},
      ],
    },
    {
      id: 'c9d8e7f6-a5b4-4321-fedc-ba9876543210',
      cells: [
        {
          link: {
            text: 'c9d8e7f6-a5b4-4321-fedc-ba9876543210',
            target: {
              test: {
                testId: 'c9d8e7f6-a5b4-4321-fedc-ba9876543210',
                jobId: 'j_876543',
              },
            },
          },
        },
        {
          text: {
            value:
              'com.google.devtools.mobileharness.infra.client.ClientTest#testDeviceAllocation',
          },
        },
        {text: {value: 'dev_user'}},
        {text: {value: 'dev_user'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_ERROR}},
        {status: {text: 'FAIL', indicator: Indicator.INDICATOR_ERROR}},
        {text: {value: '1785826150000'}},
        {text: {value: '65432'}},
        {text: {value: 'mt101-dm01.atl14.mtaas.google.com'}},
        {chips: {values: ['18271FDF600EZ1']}},
      ],
    },
  ],
};

/** Mock job search response (100% compliant with search_common.proto). */
export const MOCK_TJS_SEARCH_RESPONSE_JOB: TjsSearchResponse = {
  columns: [
    {key: 'job_id', displayName: 'Job ID'},
    {key: 'name', displayName: 'Job name'},
    {key: 'user', displayName: 'Run As'},
    {key: 'status', displayName: 'Status'},
    {key: 'start_time', displayName: 'Start time'},
    {key: 'duration', displayName: 'Duration'},
  ],
  rows: [
    {
      id: 'job-live-log-demo',
      cells: [
        {
          link: {
            text: 'job-live-log-demo',
            target: {job: {jobId: 'job-live-log-demo'}},
          },
        },
        {text: {value: 'live_wrapped_log_verification_suite'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {text: {value: '1785826210000'}},
        {text: {value: '15000'}},
      ],
    },
    {
      id: 'job_1',
      cells: [
        {link: {text: 'j_987654', target: {job: {jobId: 'j_987654'}}}},
        {text: {value: 'MobileHarness Core Tests'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {text: {value: '1723550400000'}},
        {text: {value: '124500'}},
      ],
    },
    {
      id: 'job_3',
      cells: [
        {link: {text: 'j_765432', target: {job: {jobId: 'j_765432'}}}},
        {text: {value: 'OmniLab Smoke Tests'}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1723548000000'}},
        {text: {value: '342000'}},
      ],
    },
    {
      id: 'job_2',
      cells: [
        {link: {text: 'j_876543', target: {job: {jobId: 'j_876543'}}}},
        {text: {value: 'Device Infra Integration'}},
        {text: {value: 'dev_user'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1723546800000'}},
        {text: {value: '600000'}},
      ],
    },
  ],
};

/** Mock session search response (100% compliant with search_common.proto). */
export const MOCK_TJS_SEARCH_RESPONSE_SESSION: TjsSearchResponse = {
  columns: [
    {key: 'session_id', displayName: 'Session ID'},
    {key: 'user', displayName: 'User'},
    {key: 'status', displayName: 'Status'},
    {key: 'start_time', displayName: 'Start time'},
    {key: 'duration', displayName: 'Duration'},
  ],
  rows: [
    {
      id: 'session_1',
      cells: [
        {link: {text: 's_abcdef', target: {session: {sessionId: 's_abcdef'}}}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'DONE', indicator: Indicator.INDICATOR_OK}},
        {text: {value: '1723550400000'}},
        {text: {value: '180000'}},
      ],
    },
    {
      id: 'session_3',
      cells: [
        {link: {text: 's_fedcba', target: {session: {sessionId: 's_fedcba'}}}},
        {text: {value: 'qiupingf'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {text: {value: '1723555000000'}},
        {text: {value: '60000'}},
      ],
    },
    {
      id: 'session_2',
      cells: [
        {link: {text: 's_123456', target: {session: {sessionId: 's_123456'}}}},
        {text: {value: 'dev_user'}},
        {status: {text: 'RUNNING', indicator: Indicator.INDICATOR_ACTIVE}},
        {text: {value: '1723554000000'}},
        {text: {value: '90000'}},
      ],
    },
  ],
};

/** Mock default suggestions for test search. */
export const MOCK_TJS_SUGGESTIONS_TEST_DEFAULT: TjsSuggestion[] = [
  {
    label: 'Add filter',
    mainText: [
      {text: 'Run As is ', emphasized: false},
      {text: 'qiupingf', emphasized: true},
    ],
    applyFilter: {
      pillKey: 'Run As',
      pillCondition: 'qiupingf',
      keyDisplayName: 'Run As',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  },
  {
    label: 'Add filter',
    mainText: [
      {text: 'Result is ', emphasized: false},
      {text: 'PASS', emphasized: true},
    ],
    applyFilter: {
      pillKey: 'Result',
      pillCondition: 'PASS',
      keyDisplayName: 'Result',
      filter: {
        key: 'result',
        enumValues: {values: ['PASS']},
      },
    },
  },
];

/** Mock suggestions list for job search. */
export const MOCK_TJS_SUGGESTIONS_JOB: TjsSuggestion[] = [
  {
    label: 'Add filter',
    mainText: [
      {text: 'Run As is ', emphasized: false},
      {text: 'qiupingf', emphasized: true},
    ],
    applyFilter: {
      pillKey: 'Run As',
      pillCondition: 'qiupingf',
      keyDisplayName: 'Run As',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  },
  {
    label: 'Add filter',
    mainText: [
      {text: 'Status is ', emphasized: false},
      {text: 'RUNNING', emphasized: true},
    ],
    applyFilter: {
      pillKey: 'Status',
      pillCondition: 'RUNNING',
      keyDisplayName: 'Status',
      filter: {
        key: 'status',
        enumValues: {values: ['RUNNING']},
      },
    },
  },
];

/** Mock suggestions list for session search. */
export const MOCK_TJS_SUGGESTIONS_SESSION: TjsSuggestion[] = [
  {
    label: 'Add filter',
    mainText: [
      {text: 'User is ', emphasized: false},
      {text: 'qiupingf', emphasized: true},
    ],
    applyFilter: {
      pillKey: 'User',
      pillCondition: 'qiupingf',
      keyDisplayName: 'User',
      filter: {
        key: 'user',
        stringValue: {value: 'qiupingf'},
      },
    },
  },
];

/** Mock suggestion response for test search. */
export const MOCK_TJS_SUGGESTION_RESPONSE_TEST: TjsSuggestionResponse = {
  items: MOCK_TJS_SUGGESTIONS_TEST_DEFAULT,
};

/** Mock suggestion response for job search. */
export const MOCK_TJS_SUGGESTION_RESPONSE_JOB: TjsSuggestionResponse = {
  items: MOCK_TJS_SUGGESTIONS_JOB,
};

/** Mock suggestion response for session search. */
export const MOCK_TJS_SUGGESTION_RESPONSE_SESSION: TjsSuggestionResponse = {
  items: MOCK_TJS_SUGGESTIONS_SESSION,
};

/** Mock resolve chips response. */
export const MOCK_TJS_RESOLVE_CHIPS_RESPONSE: TjsResolveChipsResponse = {
  chips: [
    {
      pillKey: 'Result',
      pillCondition: 'PASS',
      keyDisplayName: 'Result',
    },
    {
      pillKey: 'Status',
      pillCondition: 'RUNNING',
      keyDisplayName: 'Status',
    },
    {
      pillKey: 'Run As',
      pillCondition: 'qiupingf',
      keyDisplayName: 'Run As',
    },
  ],
};
