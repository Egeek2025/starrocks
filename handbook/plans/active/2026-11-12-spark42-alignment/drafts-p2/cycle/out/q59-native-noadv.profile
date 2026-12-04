Explain String
Summary
    QueryId: 01a1eedb-ea24-7485-b4b3-28fde1849c15
    Version: UNKNOWN-UNKNOWN
    State: Finished
    TotalTime: 1s491ms
        ExecutionTime: 1s432ms [Scan: 246.790ms (17.23%), Network: 6s850ms (478.35%), ResultDeliverTime: 0ns (0.00%), ScheduleTime: 1s422ms (99.30%)]
        CollectProfileTime: 7ms
        FrontendProfileMergeTime: 12.012ms
    QueryPeakMemoryUsage: ?, QueryAllocatedMemoryUsage: 44.125 GB
    Top Most Time-consuming Nodes:
        1. EXCHANGE (id=2) [SHUFFLE]: 8s95ms (90.03%)
        2. OLAP_SCAN (id=0) : 408.764ms (4.55%)
        3. AGGREGATION (id=3) [finalize, merge]: 186.851ms (2.08%)
        4. AGGREGATION (id=1) [serialize, update]: 183.077ms (2.04%)
        5. EXCHANGE (id=10) [SHUFFLE]: 44.848ms (0.50%)
        6. HASH_JOIN (id=38) [INNER JOIN, PARTITIONED]: 7.300ms (0.08%)
        7. EXCHANGE (id=12) [SHUFFLE]: 6.172ms (0.07%)
        8. TOP_N (id=40) [ROW_NUMBER, TOP-N]: 6.149ms (0.07%)
        9. EXCHANGE (id=25) [SHUFFLE]: 6.112ms (0.07%)
        10. EXCHANGE (id=4) [SHUFFLE]: 6.101ms (0.07%)
    Top Most Memory-consuming Nodes:
    NonDefaultVariables:
        enable_adaptive_sink_dop: false -> true
        enable_plan_advisor: true -> false
        enable_profile: false -> true
Fragment 0
│   BackendNum: 1
│   InstancePeakMemoryUsage: 237.358 KB, InstanceAllocatedMemoryUsage: 333.555 KB
│   PrepareTime: ?
└──RESULT_SINK
   │   TotalTime: 344.935us (0.00%) [CPUTime: 344.935us]
   │   OutputRows: 100
   │   SinkType: MYSQL_PROTOCAL
   └──DECODE (id=43) 
      │   Estimates: [row: 100, cpu: 0.00, memory: 0.00, network: 0.00, cost: 2566217156.48]
      │   TotalTime: 13.342us (0.00%) [CPUTime: 13.342us]
      │   OutputRows: 100
      └──PROJECT (id=42) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 71.516us (0.00%) [CPUTime: 71.516us]
         │   OutputRows: 100
         │   Expression: [93: d_week_seq, 132: s_store_id, 124: sum / 246: sum, ...]
         └──MERGE_EXCHANGE (id=41) [GATHER]
                Estimates: [row: 100, cpu: 25075068.66, memory: 53911397.62, network: 0.00, cost: 2566217156.48]
                TotalTime: 844.046us (0.01%) [CPUTime: 316.413us, NetworkTime: 527.633us]
                OutputRows: 100
                PeakMemory: ?, AllocatedMemory: ?

Fragment 1
│   BackendNum: 1
│   InstancePeakMemoryUsage: 195.506 MB, InstanceAllocatedMemoryUsage: 565.383 MB
│   PrepareTime: 9.323ms
└──DATA_STREAM_SINK (id=41)
   │   PartitionType: UNPARTITIONED
   └──TOP_N (id=40) [ROW_NUMBER, TOP-N]
      │   Estimates: [row: 100, cpu: 966290.21, memory: 25191.79, network: 966290.21, cost: 33661038.63]
      │   TotalTime: 6.149ms (0.07%) [CPUTime: 6.149ms]
      │   OutputRows: 100
      │   PeakMemory: ?, AllocatedMemory: ?
      │   OrderByExprs: [<slot 343> 343: s_store_name, <slot 132> 132: s_store_id, ...]
      └──PROJECT (id=39) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 60.131us (0.00%) [CPUTime: 60.131us]
         │   OutputRows: 512.148K (512148)
         │   Expression: [93: d_week_seq, 124: sum, 125: sum, 126: sum, 127: sum, 128: sum, 129: sum, ...]
         └──HASH_JOIN (id=38) [INNER JOIN, PARTITIONED]
            │   Estimates: [row: 3835, cpu: 2808031.72, memory: 934216.71, network: 0.00, cost: 31678074.63]
            │   TotalTime: 7.300ms (0.08%) [CPUTime: 7.300ms]
            │   OutputRows: 512.148K (512148)
            │   PeakMemory: ?, AllocatedMemory: ?
            │   BuildTime: 2.663ms
            │   ProbeTime: 2.332ms
            │   EqJoinConjuncts: [254: s_store_id = 132: s_store_id, 318: subtract = 317: cast]
            │   SubordinateOperators: 
            │       CHUNK_ACCUMULATE
            ├──<PROBE> EXCHANGE (id=24) [SHUFFLE]
            │      Estimates: [row: 6672, cpu: 907524.80, memory: 0.00, network: 0.00, cost: 14394659.33]
            │      TotalTime: 6.045ms (0.07%) [CPUTime: 3.874ms, NetworkTime: 2.171ms]
            │      OutputRows: 73.365K (73365)
            │      PeakMemory: ?, AllocatedMemory: ?
            └──<BUILD> EXCHANGE (id=37) [SHUFFLE]
                   Estimates: [row: 6672, cpu: 934216.71, memory: 0.00, network: 0.00, cost: 14418283.31]
                   TotalTime: 5.753ms (0.06%) [CPUTime: 3.667ms, NetworkTime: 2.086ms]
                   OutputRows: 73.365K (73365)
                   PeakMemory: ?, AllocatedMemory: ?

Fragment 2
│   BackendNum: 1
│   InstancePeakMemoryUsage: 37.792 MB, InstanceAllocatedMemoryUsage: 86.745 MB
│   PrepareTime: 6.598ms
└──DATA_STREAM_SINK (id=37)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [132: s_store_id, 317: cast]
   └──PROJECT (id=36) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 47.258us (0.00%) [CPUTime: 47.258us]
      │   OutputRows: 73.365K (73365)
      │   Expression: [93: d_week_seq, 124: sum, 125: sum, 126: sum, 127: sum, 128: sum, 129: sum, ...]
      └──HASH_JOIN (id=35) [BROADCAST, INNER JOIN]
         │   Estimates: [row: 6672, cpu: 1824119.15, memory: 8040.00, network: 0.00, cost: 13938102.89]
         │   TotalTime: 664.116us (0.01%) [CPUTime: 664.116us]
         │   OutputRows: 73.365K (73365)
         │   PeakMemory: ?, AllocatedMemory: ?
         │   BuildTime: 356.495us
         │   ProbeTime: 284.664us
         │   EqJoinConjuncts: [74: ss_store_sk = 131: s_store_sk]
         │   SubordinateOperators: 
         │       CHUNK_ACCUMULATE
         │       LOCAL_EXCHANGE [Passthrough]
         ├──<PROBE> PROJECT (id=32) 
         │  │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │  │   TotalTime: 18.123us (0.00%) [CPUTime: 18.123us]
         │  │   OutputRows: 73.730K (73730)
         │  │   Expression: [74: ss_store_sk, 93: d_week_seq, 124: sum, 125: sum, 126: sum, 127: sum, ...]
         │  └──HASH_JOIN (id=31) [BROADCAST, INNER JOIN]
         │     │   Estimates: [row: 6706, cpu: 25906767.39, memory: 1339.23, network: 0.00, cost: 12962758.32]
         │     │   TotalTime: 1.170ms (0.01%) [CPUTime: 1.170ms]
         │     │   OutputRows: 73.730K (73730)
         │     │   PeakMemory: ?, AllocatedMemory: ?
         │     │   BuildTime: 773.294us
         │     │   ProbeTime: 376.827us
         │     │   EqJoinConjuncts: [93: d_week_seq = 164: d_week_seq]
         │     │   SubordinateOperators: 
         │     │       CHUNK_ACCUMULATE
         │     │       LOCAL_EXCHANGE [Passthrough]
         │     ├──<PROBE> SELECT (id=27) 
         │     │  │   Estimates: [row: 209272, cpu: 0.00, memory: 0.00, network: 0.00, cost: 0.00]
         │     │  │   TotalTime: 32.877us (0.00%) [CPUTime: 32.877us]
         │     │  │   OutputRows: 10.706K (10706)
         │     │  │   Predicates: [CAST(93: d_week_seq AS BIGINT) IS NOT NULL]
         │     │  └──PROJECT (id=26) 
         │     │     │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │     │   TotalTime: 21.636us (0.00%) [CPUTime: 21.636us]
         │     │     │   OutputRows: 10.706K (10706)
         │     │     │   Expression: [9: ss_store_sk, 28: d_week_seq, 59: sum, 60: sum, 61: sum, 62: sum, 63: sum, ...]
         │     │     └──EXCHANGE (id=25) [SHUFFLE]
         │     │            Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │            TotalTime: 6.112ms (0.07%) [CPUTime: 3.792ms, NetworkTime: 2.320ms]
         │     │            OutputRows: 10.706K (10706)
         │     │            PeakMemory: ?, AllocatedMemory: ?
         │     │            RuntimeFilter: 52.924K (52924) -> 10.706K (10706) (79.77%)
         │     │            SubordinateOperators: 
         │     │                CHUNK_ACCUMULATE
         │     └──<BUILD> EXCHANGE (id=30) [BROADCAST]
         │            Estimates: [row: 334, cpu: 1339.23, memory: 1339.23, network: 1339.23, cost: 6696.16]
         │            TotalTime: 1.199ms (0.01%) [CPUTime: 113.538us, NetworkTime: 1.086ms]
         │            OutputRows: 365
         │            PeakMemory: ?, AllocatedMemory: ?
         └──<BUILD> EXCHANGE (id=34) [BROADCAST]
                Estimates: [row: 402, cpu: 8040.00, memory: 8040.00, network: 8040.00, cost: 43267.50]
                TotalTime: 1.278ms (0.01%) [CPUTime: 134.064us, NetworkTime: 1.144ms]
                OutputRows: 402
                PeakMemory: ?, AllocatedMemory: ?

Fragment 3
│   BackendNum: 1
│   InstancePeakMemoryUsage: 994.733 KB, InstanceAllocatedMemoryUsage: 1.935 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=34)
   │   PartitionType: UNPARTITIONED
   └──OLAP_SCAN (id=33) 
          Estimates: [row: 402, cpu: 9615.00, memory: 0.00, network: 0.00, cost: 4807.50]
          TotalTime: 1.006ms (0.01%) [CPUTime: 715.828us, ScanTime: 290.682us]
          OutputRows: 402
          Table: store
          SubordinateOperators: 
              NOOP
              OLAP_SCAN_PREPARE

Fragment 4
│   BackendNum: 1
│   InstancePeakMemoryUsage: 925.688 KB, InstanceAllocatedMemoryUsage: 2.274 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=30)
   │   PartitionType: UNPARTITIONED
   └──PROJECT (id=29) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 9.612us (0.00%) [CPUTime: 9.612us]
      │   OutputRows: 365
      │   Expression: [164: d_week_seq]
      └──OLAP_SCAN (id=28) 
             Estimates: [row: 334, cpu: 2678.46, memory: 0.00, network: 0.00, cost: 1339.23]
             TotalTime: 973.795us (0.01%) [CPUTime: 739.015us, ScanTime: 234.780us]
             OutputRows: 365
             Table: date_dim
             SubordinateOperators: 
                 CHUNK_ACCUMULATE
                 NOOP
                 OLAP_SCAN_PREPARE

Fragment 5
│   BackendNum: 1
│   InstancePeakMemoryUsage: 34.096 MB, InstanceAllocatedMemoryUsage: 82.422 MB
│   PrepareTime: 6.507ms
└──DATA_STREAM_SINK (id=24)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [254: s_store_id, 318: subtract]
   └──PROJECT (id=23) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 23.339us (0.00%) [CPUTime: 23.339us]
      │   OutputRows: 73.365K (73365)
      │   Expression: [246: sum, 247: sum, 248: sum, 249: sum, 250: sum, 251: sum, 252: sum, ...]
      └──HASH_JOIN (id=22) [BROADCAST, INNER JOIN]
         │   Estimates: [row: 6672, cpu: 1798107.82, memory: 8040.00, network: 0.00, cost: 13940896.93]
         │   TotalTime: 506.716us (0.01%) [CPUTime: 506.716us]
         │   OutputRows: 73.365K (73365)
         │   PeakMemory: ?, AllocatedMemory: ?
         │   BuildTime: 207.721us
         │   ProbeTime: 278.311us
         │   EqJoinConjuncts: [196: ss_store_sk = 253: s_store_sk]
         │   SubordinateOperators: 
         │       CHUNK_ACCUMULATE
         │       LOCAL_EXCHANGE [Passthrough]
         ├──<PROBE> PROJECT (id=19) 
         │  │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │  │   TotalTime: 83.886us (0.00%) [CPUTime: 83.886us]
         │  │   OutputRows: 73.730K (73730)
         │  │   Expression: [196: ss_store_sk, 246: sum, 247: sum, 248: sum, 249: sum, 250: sum, 251: sum, ...]
         │  └──HASH_JOIN (id=18) [BROADCAST, INNER JOIN]
         │     │   Estimates: [row: 6706, cpu: 25960416.79, memory: 1339.23, network: 0.00, cost: 12989583.02]
         │     │   TotalTime: 585.470us (0.01%) [CPUTime: 585.470us]
         │     │   OutputRows: 73.730K (73730)
         │     │   PeakMemory: ?, AllocatedMemory: ?
         │     │   BuildTime: 169.511us
         │     │   ProbeTime: 394.615us
         │     │   EqJoinConjuncts: [215: d_week_seq = 286: d_week_seq]
         │     │   SubordinateOperators: 
         │     │       CHUNK_ACCUMULATE
         │     │       LOCAL_EXCHANGE [Passthrough]
         │     ├──<PROBE> SELECT (id=14) 
         │     │  │   Estimates: [row: 209272, cpu: 0.00, memory: 0.00, network: 0.00, cost: 0.00]
         │     │  │   TotalTime: 32.421us (0.00%) [CPUTime: 32.421us]
         │     │  │   OutputRows: 10.706K (10706)
         │     │  │   Predicates: [CAST(215: d_week_seq AS BIGINT) - 52 IS NOT NULL]
         │     │  └──PROJECT (id=13) 
         │     │     │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │     │   TotalTime: 23.110us (0.00%) [CPUTime: 23.110us]
         │     │     │   OutputRows: 10.706K (10706)
         │     │     │   Expression: [9: ss_store_sk, 28: d_week_seq, 59: sum, 60: sum, 61: sum, 62: sum, 63: sum, ...]
         │     │     └──EXCHANGE (id=12) [SHUFFLE]
         │     │            Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │            TotalTime: 6.172ms (0.07%) [CPUTime: 3.712ms, NetworkTime: 2.460ms]
         │     │            OutputRows: 10.706K (10706)
         │     │            PeakMemory: ?, AllocatedMemory: ?
         │     │            RuntimeFilter: 52.924K (52924) -> 10.706K (10706) (79.77%)
         │     │            SubordinateOperators: 
         │     │                CHUNK_ACCUMULATE
         │     └──<BUILD> EXCHANGE (id=17) [BROADCAST]
         │            Estimates: [row: 334, cpu: 1339.23, memory: 1339.23, network: 1339.23, cost: 6696.16]
         │            TotalTime: 1.188ms (0.01%) [CPUTime: 104.870us, NetworkTime: 1.084ms]
         │            OutputRows: 365
         │            PeakMemory: ?, AllocatedMemory: ?
         └──<BUILD> EXCHANGE (id=21) [BROADCAST]
                Estimates: [row: 402, cpu: 8040.00, memory: 8040.00, network: 8040.00, cost: 36180.00]
                TotalTime: 1.384ms (0.02%) [CPUTime: 186.572us, NetworkTime: 1.198ms]
                OutputRows: 402
                PeakMemory: ?, AllocatedMemory: ?

Fragment 6
│   BackendNum: 1
│   InstancePeakMemoryUsage: 852.102 KB, InstanceAllocatedMemoryUsage: 1.614 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=21)
   │   PartitionType: UNPARTITIONED
   └──OLAP_SCAN (id=20) 
          Estimates: [row: 402, cpu: 8040.00, memory: 0.00, network: 0.00, cost: 4020.00]
          TotalTime: 942.115us (0.01%) [CPUTime: 645.195us, ScanTime: 296.920us]
          OutputRows: 402
          Table: store
          SubordinateOperators: 
              NOOP
              OLAP_SCAN_PREPARE

Fragment 7
│   BackendNum: 1
│   InstancePeakMemoryUsage: 959.844 KB, InstanceAllocatedMemoryUsage: 2.292 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=17)
   │   PartitionType: UNPARTITIONED
   └──PROJECT (id=16) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 10.363us (0.00%) [CPUTime: 10.363us]
      │   OutputRows: 365
      │   Expression: [286: d_week_seq]
      └──OLAP_SCAN (id=15) 
             Estimates: [row: 334, cpu: 2678.46, memory: 0.00, network: 0.00, cost: 1339.23]
             TotalTime: 870.729us (0.01%) [CPUTime: 583.103us, ScanTime: 287.626us]
             OutputRows: 365
             Table: date_dim
             SubordinateOperators: 
                 CHUNK_ACCUMULATE
                 NOOP
                 OLAP_SCAN_PREPARE

Fragment 8
│   BackendNum: 1
│   InstancePeakMemoryUsage: 72.056 MB, InstanceAllocatedMemoryUsage: 251.793 MB
│   PrepareTime: 2.493ms
└──MULTI_CAST_DATA_SINK (ids=[12, 25])
   │   PartitionType: RANDOM
   └──AGGREGATION (id=11) [finalize, merge]
      │   Estimates: [row: 209272, cpu: 0.00, memory: 0.00, network: 0.00, cost: 2412072621.11]
      │   TotalTime: 3.875ms (0.04%) [CPUTime: 3.875ms]
      │   OutputRows: 52.924K (52924)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [sum(65: sum), sum(59: sum), sum(60: sum), sum(61: sum), sum(62: sum), ...]
      │   GroupingExprs: [28: d_week_seq, 9: ss_store_sk]
      │   SubordinateOperators: 
      │       MULTI_CAST_LOCAL_EXCHANGE
      └──EXCHANGE (id=10) [SHUFFLE]
             Estimates: [row: 209272, cpu: 2507506.87, memory: 0.00, network: 0.00, cost: 2349384949.45]
             TotalTime: 44.848ms (0.50%) [CPUTime: 11.615ms, NetworkTime: 33.233ms]
             OutputRows: 363.519K (363519)
             PeakMemory: ?, AllocatedMemory: ?

Fragment 9
│   BackendNum: 1
│   InstancePeakMemoryUsage: 232.520 MB, InstanceAllocatedMemoryUsage: 638.416 MB
│   PrepareTime: 7.614ms
└──DATA_STREAM_SINK (id=10)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [28: d_week_seq, 9: ss_store_sk]
   └──AGGREGATION (id=9) [serialize, update]
      │   Estimates: [row: 209272, cpu: 2980524.99, memory: 2507506.87, network: 0.00, cost: 2348131196.02]
      │   TotalTime: 4.913ms (0.05%) [CPUTime: 4.913ms]
      │   OutputRows: 363.519K (363519)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [sum(319: sum), sum(320: sum), sum(321: sum), sum(322: sum), ...]
      │   GroupingExprs: [28: d_week_seq, 9: ss_store_sk]
      └──PROJECT (id=8) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 1.167ms (0.01%) [CPUTime: 1.167ms]
         │   OutputRows: 368.246K (368246)
         │   Expression: [9: ss_store_sk, 28: d_week_seq, ...]
         └──HASH_JOIN (id=7) [INNER JOIN, PARTITIONED]
            │   Estimates: [row: 209272, cpu: 34086960.35, memory: 1106171.00, network: 0.00, cost: 2341625919.79]
            │   TotalTime: 1.939ms (0.02%) [CPUTime: 1.939ms]
            │   OutputRows: 368.246K (368246)
            │   PeakMemory: ?, AllocatedMemory: ?
            │   BuildTime: 848.491us
            │   ProbeTime: 670.353us
            │   EqJoinConjuncts: [3: ss_sold_date_sk = 24: d_date_sk]
            │   SubordinateOperators: 
            │       CHUNK_ACCUMULATE
            ├──<PROBE> EXCHANGE (id=4) [SHUFFLE]
            │      Estimates: [row: 207820, cpu: 3175539.47, memory: 0.00, network: 0.00, cost: 2321808370.16]
            │      TotalTime: 6.101ms (0.07%) [CPUTime: 5.941ms, NetworkTime: 160.274us]
            │      OutputRows: 368.246K (368246)
            │      PeakMemory: ?, AllocatedMemory: ?
            └──<BUILD> EXCHANGE (id=6) [SHUFFLE]
                   Estimates: [row: 73049, cpu: 1106171.00, memory: 0.00, network: 0.00, cost: 1106171.00]
                   TotalTime: 2.153ms (0.02%) [CPUTime: 1.508ms, NetworkTime: 644.565us]
                   OutputRows: 73.049K (73049)
                   PeakMemory: ?, AllocatedMemory: ?

Fragment 10
│   BackendNum: 1
│   InstancePeakMemoryUsage: 3.589 MB, InstanceAllocatedMemoryUsage: 14.347 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=6)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [24: d_date_sk]
   └──OLAP_SCAN (id=5) 
          Estimates: [row: 73049, cpu: 1106171.00, memory: 0.00, network: 0.00, cost: 553085.50]
          TotalTime: 1.431ms (0.02%) [CPUTime: 760.605us, ScanTime: 670.668us]
          OutputRows: 73.049K (73049)
          Table: date_dim
          SubordinateOperators: 
              CHUNK_ACCUMULATE
              NOOP
              OLAP_SCAN_PREPARE

Fragment 11
│   BackendNum: 1
│   InstancePeakMemoryUsage: 136.845 MB, InstanceAllocatedMemoryUsage: 16.348 GB
│   PrepareTime: 2.455ms
└──DATA_STREAM_SINK (id=4)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [3: ss_sold_date_sk]
   └──AGGREGATION (id=3) [finalize, merge]
      │   Estimates: [row: 207820, cpu: 3175539.47, memory: 3175539.47, network: 0.00, cost: 2320220600.43]
      │   TotalTime: 186.851ms (2.08%) [CPUTime: 186.851ms]
      │   OutputRows: 368.246K (368246)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [sum(326: sum)]
      │   GroupingExprs: [3: ss_sold_date_sk, 9: ss_store_sk]
      └──EXCHANGE (id=2) [SHUFFLE]
             Estimates: [row: 207820, cpu: 317553.95, memory: 0.00, network: 0.00, cost: 2312281751.76]
             TotalTime: 8s95ms (90.03%) [CPUTime: 1s293ms, NetworkTime: 6s802ms]
             OutputRows: 274.755M (274754706)
             PeakMemory: ?, AllocatedMemory: ?
             Detail Timers: 

Fragment 12
│   BackendNum: 1
│   InstancePeakMemoryUsage: 7.242 GB, InstanceAllocatedMemoryUsage: 26.168 GB
│   PrepareTime: 5.042ms
└──DATA_STREAM_SINK (id=2)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [3: ss_sold_date_sk, 9: ss_store_sk]
   └──AGGREGATION (id=1) [serialize, update]
      │   Estimates: [row: 207820, cpu: 420270521.25, memory: 317553.95, network: 0.00, cost: 2312122974.79]
      │   TotalTime: 183.077ms (2.04%) [CPUTime: 183.077ms]
      │   OutputRows: 274.755M (274754706)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [sum(14: ss_sales_price)]
      │   GroupingExprs: [3: ss_sold_date_sk, 9: ss_store_sk]
      │   SubordinateOperators: 
      │       LOCAL_EXCHANGE [Passthrough]
      └──OLAP_SCAN (id=0) 
             Estimates: [row: 275041999, cpu: 4202705212.54, memory: 0.00, network: 0.00, cost: 2101352606.27]
             TotalTime: 408.764ms (4.55%) [CPUTime: 163.754ms, ScanTime: 245.010ms]
             OutputRows: 275.042M (275041999)
             RuntimeFilter: 275.042M (275041999) -> 275.042M (275041999) (0.00%)
             Table: store_sales
             SubordinateOperators: 
                 CHUNK_ACCUMULATE
                 NOOP
                 OLAP_SCAN_PREPARE

rc=0 elapsed .199322107 s
