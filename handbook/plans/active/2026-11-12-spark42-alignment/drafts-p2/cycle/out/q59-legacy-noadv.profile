Explain String
Summary
    QueryId: 01a1eedb-cc43-7c06-b167-f5fee768c3cf
    Version: UNKNOWN-UNKNOWN
    State: Finished
    TotalTime: 5s267ms
        ExecutionTime: 5s209ms [Scan: 667.197ms (12.81%), Network: 10s391ms (199.48%), ResultDeliverTime: 0ns (0.00%), ScheduleTime: 5s201ms (99.85%)]
        CollectProfileTime: 6ms
        FrontendProfileMergeTime: 14.278ms
    QueryPeakMemoryUsage: ?, QueryAllocatedMemoryUsage: 281.826 GB
    Top Most Time-consuming Nodes:
        1. EXCHANGE (id=6) [SHUFFLE]: 14s859ms (69.43%)
        2. AGGREGATION (id=5) [serialize, update]: 2s987ms (13.96%)
        3. AGGREGATION (id=7) [finalize, merge]: 1s277ms (5.97%)
        4. PROJECT (id=4) : 1s180ms (5.51%)
        5. OLAP_SCAN (id=0) : 793.098ms (3.71%)
        6. HASH_JOIN (id=3) [BROADCAST, INNER JOIN]: 244.560ms (1.14%)
        7. HASH_JOIN (id=34) [INNER JOIN, PARTITIONED]: 9.612ms (0.04%)
        8. EXCHANGE (id=20) [SHUFFLE]: 6.584ms (0.03%)
        9. EXCHANGE (id=33) [SHUFFLE]: 6.290ms (0.03%)
        10. EXCHANGE (id=8) [SHUFFLE]: 6.243ms (0.03%)
    Top Most Memory-consuming Nodes:
    NonDefaultVariables:
        enable_adaptive_sink_dop: false -> true
        enable_plan_advisor: true -> false
        enable_profile: false -> true
        spark_ansi_enabled: default -> false
        sql_dialect: StarRocks -> spark
Fragment 0
│   BackendNum: 1
│   InstancePeakMemoryUsage: 259.352 KB, InstanceAllocatedMemoryUsage: 366.375 KB
│   PrepareTime: ?
└──RESULT_SINK
   │   TotalTime: 358.869us (0.00%) [CPUTime: 358.869us]
   │   OutputRows: 100
   │   SinkType: MYSQL_PROTOCAL
   └──DECODE (id=39) 
      │   Estimates: [row: 100, cpu: 0.00, memory: 0.00, network: 0.00, cost: 18085315588.72]
      │   TotalTime: 10.211us (0.00%) [CPUTime: 10.211us]
      │   OutputRows: 100
      └──PROJECT (id=38) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 58.735us (0.00%) [CPUTime: 58.735us]
         │   OutputRows: 100
         │   Expression: [93: d_week_seq, 132: s_store_id, ...]
         └──MERGE_EXCHANGE (id=37) [GATHER]
                Estimates: [row: 100, cpu: 75764320.22, memory: 162893288.48, network: 0.00, cost: 18085315588.72]
                TotalTime: 637.687us (0.00%) [CPUTime: 253.814us, NetworkTime: 383.873us]
                OutputRows: 100
                PeakMemory: ?, AllocatedMemory: ?

Fragment 1
│   BackendNum: 1
│   InstancePeakMemoryUsage: 213.671 MB, InstanceAllocatedMemoryUsage: 586.128 MB
│   PrepareTime: 12.243ms
└──DATA_STREAM_SINK (id=37)
   │   PartitionType: UNPARTITIONED
   └──TOP_N (id=36) [ROW_NUMBER, TOP-N]
      │   Estimates: [row: 100, cpu: 17270752.54, memory: 13991.79, network: 17270752.54, cost: 137907605.75]
      │   TotalTime: 5.296ms (0.02%) [CPUTime: 5.296ms]
      │   OutputRows: 100
      │   PeakMemory: ?, AllocatedMemory: ?
      │   OrderByExprs: [<slot 318> 318: s_store_name, <slot 132> 132: s_store_id, ...]
      └──PROJECT (id=35) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 61.391us (0.00%) [CPUTime: 61.391us]
         │   OutputRows: 512.148K (512148)
         │   Expression: [93: d_week_seq, 124: spark_sum, 125: spark_sum, 126: spark_sum, ...]
         └──HASH_JOIN (id=34) [INNER JOIN, PARTITIONED]
            │   Estimates: [row: 123434, cpu: 23024594.00, memory: 2876920.73, network: 0.00, cost: 103338117.08]
            │   TotalTime: 9.612ms (0.04%) [CPUTime: 9.612ms]
            │   OutputRows: 512.148K (512148)
            │   PeakMemory: ?, AllocatedMemory: ?
            │   BuildTime: 5.334ms
            │   ProbeTime: 2.123ms
            │   EqJoinConjuncts: [254: s_store_id = 132: s_store_id, ...]
            │   SubordinateOperators: 
            │       CHUNK_ACCUMULATE
            ├──<PROBE> EXCHANGE (id=20) [SHUFFLE]
            │      Estimates: [row: 37854, cpu: 2876920.73, memory: 0.00, network: 0.00, cost: 43553468.08]
            │      TotalTime: 6.584ms (0.03%) [CPUTime: 4.306ms, NetworkTime: 2.278ms]
            │      OutputRows: 73.365K (73365)
            │      PeakMemory: ?, AllocatedMemory: ?
            └──<BUILD> EXCHANGE (id=33) [SHUFFLE]
                   Estimates: [row: 37854, cpu: 2876920.73, memory: 0.00, network: 0.00, cost: 43636717.42]
                   TotalTime: 6.290ms (0.03%) [CPUTime: 4.385ms, NetworkTime: 1.905ms]
                   OutputRows: 73.365K (73365)
                   PeakMemory: ?, AllocatedMemory: ?

Fragment 2
│   BackendNum: 1
│   InstancePeakMemoryUsage: 35.179 MB, InstanceAllocatedMemoryUsage: 83.877 MB
│   PrepareTime: 9.718ms
└──DATA_STREAM_SINK (id=33)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [132: s_store_id, 93: d_week_seq]
   └──PROJECT (id=32) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 16.981us (0.00%) [CPUTime: 16.981us]
      │   OutputRows: 73.365K (73365)
      │   Expression: [93: d_week_seq, 124: spark_sum, 125: spark_sum, 126: spark_sum, ...]
      └──HASH_JOIN (id=31) [BROADCAST, INNER JOIN]
         │   Estimates: [row: 37854, cpu: 5757175.40, memory: 8040.00, network: 0.00, cost: 42124102.34]
         │   TotalTime: 1.244ms (0.01%) [CPUTime: 1.244ms]
         │   OutputRows: 73.365K (73365)
         │   PeakMemory: ?, AllocatedMemory: ?
         │   BuildTime: 848.437us
         │   ProbeTime: 377.197us
         │   EqJoinConjuncts: [74: ss_store_sk = 131: s_store_sk]
         │   SubordinateOperators: 
         │       CHUNK_ACCUMULATE
         │       LOCAL_EXCHANGE [Passthrough]
         ├──<PROBE> PROJECT (id=28) 
         │  │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │  │   TotalTime: 18.988us (0.00%) [CPUTime: 18.988us]
         │  │   OutputRows: 73.730K (73730)
         │  │   Expression: [74: ss_store_sk, 93: d_week_seq, 124: spark_sum, 125: spark_sum, ...]
         │  └──HASH_JOIN (id=27) [BROADCAST, INNER JOIN]
         │     │   Estimates: [row: 38042, cpu: 78345710.03, memory: 1339.23, network: 0.00, cost: 39182229.64]
         │     │   TotalTime: 605.906us (0.00%) [CPUTime: 605.906us]
         │     │   OutputRows: 73.730K (73730)
         │     │   PeakMemory: ?, AllocatedMemory: ?
         │     │   BuildTime: 181.920us
         │     │   ProbeTime: 394.490us
         │     │   EqJoinConjuncts: [93: d_week_seq = 164: d_week_seq]
         │     │   SubordinateOperators: 
         │     │       CHUNK_ACCUMULATE
         │     │       LOCAL_EXCHANGE [Passthrough]
         │     ├──<PROBE> SELECT (id=23) 
         │     │  │   Estimates: [row: 1187154, cpu: 0.00, memory: 0.00, network: 0.00, cost: 0.00]
         │     │  │   TotalTime: 22.710us (0.00%) [CPUTime: 22.710us]
         │     │  │   OutputRows: 10.706K (10706)
         │     │  │   Predicates: [93: d_week_seq IS NOT NULL]
         │     │  └──PROJECT (id=22) 
         │     │     │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │     │   TotalTime: 21.546us (0.00%) [CPUTime: 21.546us]
         │     │     │   OutputRows: 10.706K (10706)
         │     │     │   Expression: [9: ss_store_sk, 28: d_week_seq, 59: spark_sum, 60: spark_sum, ...]
         │     │     └──EXCHANGE (id=21) [SHUFFLE]
         │     │            Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │            TotalTime: 6.088ms (0.03%) [CPUTime: 3.316ms, NetworkTime: 2.772ms]
         │     │            OutputRows: 10.706K (10706)
         │     │            PeakMemory: ?, AllocatedMemory: ?
         │     │            RuntimeFilter: 52.924K (52924) -> 10.706K (10706) (79.77%)
         │     │            SubordinateOperators: 
         │     │                CHUNK_ACCUMULATE
         │     └──<BUILD> EXCHANGE (id=26) [BROADCAST]
         │            Estimates: [row: 334, cpu: 1339.23, memory: 1339.23, network: 1339.23, cost: 6696.16]
         │            TotalTime: 1.323ms (0.01%) [CPUTime: 95.733us, NetworkTime: 1.228ms]
         │            OutputRows: 365
         │            PeakMemory: ?, AllocatedMemory: ?
         └──<BUILD> EXCHANGE (id=30) [BROADCAST]
                Estimates: [row: 402, cpu: 8040.00, memory: 8040.00, network: 8040.00, cost: 43267.50]
                TotalTime: 1.541ms (0.01%) [CPUTime: 116.939us, NetworkTime: 1.425ms]
                OutputRows: 402
                PeakMemory: ?, AllocatedMemory: ?

Fragment 3
│   BackendNum: 1
│   InstancePeakMemoryUsage: 988.655 KB, InstanceAllocatedMemoryUsage: 1.936 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=30)
   │   PartitionType: UNPARTITIONED
   └──OLAP_SCAN (id=29) 
          Estimates: [row: 402, cpu: 9615.00, memory: 0.00, network: 0.00, cost: 4807.50]
          TotalTime: 1.042ms (0.00%) [CPUTime: 699.411us, ScanTime: 342.661us]
          OutputRows: 402
          Table: store
          SubordinateOperators: 
              NOOP
              OLAP_SCAN_PREPARE

Fragment 4
│   BackendNum: 1
│   InstancePeakMemoryUsage: 968.280 KB, InstanceAllocatedMemoryUsage: 2.264 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=26)
   │   PartitionType: UNPARTITIONED
   └──PROJECT (id=25) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 9.144us (0.00%) [CPUTime: 9.144us]
      │   OutputRows: 365
      │   Expression: [164: d_week_seq]
      └──OLAP_SCAN (id=24) 
             Estimates: [row: 334, cpu: 2678.46, memory: 0.00, network: 0.00, cost: 1339.23]
             TotalTime: 1.009ms (0.00%) [CPUTime: 588.321us, ScanTime: 421.651us]
             OutputRows: 365
             Table: date_dim
             SubordinateOperators: 
                 CHUNK_ACCUMULATE
                 NOOP
                 OLAP_SCAN_PREPARE

Fragment 5
│   BackendNum: 1
│   InstancePeakMemoryUsage: 32.987 MB, InstanceAllocatedMemoryUsage: 76.794 MB
│   PrepareTime: 9.530ms
└──DATA_STREAM_SINK (id=20)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [254: s_store_id, 317: spark_subtract]
   └──PROJECT (id=19) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 21.857us (0.00%) [CPUTime: 21.857us]
      │   OutputRows: 73.365K (73365)
      │   Expression: [246: spark_sum, 247: spark_sum, 248: spark_sum, 249: spark_sum, ...]
      └──HASH_JOIN (id=18) [BROADCAST, INNER JOIN]
         │   Estimates: [row: 37854, cpu: 5608865.95, memory: 8040.00, network: 0.00, cost: 42115007.71]
         │   TotalTime: 466.002us (0.00%) [CPUTime: 466.002us]
         │   OutputRows: 73.365K (73365)
         │   PeakMemory: ?, AllocatedMemory: ?
         │   BuildTime: 173.045us
         │   ProbeTime: 277.524us
         │   EqJoinConjuncts: [196: ss_store_sk = 253: s_store_sk]
         │   SubordinateOperators: 
         │       CHUNK_ACCUMULATE
         │       LOCAL_EXCHANGE [Passthrough]
         ├──<PROBE> PROJECT (id=15) 
         │  │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │  │   TotalTime: 56.903us (0.00%) [CPUTime: 56.903us]
         │  │   OutputRows: 73.730K (73730)
         │  │   Expression: [196: ss_store_sk, 246: spark_sum, 247: spark_sum, 248: spark_sum, ...]
         │  └──HASH_JOIN (id=14) [BROADCAST, INNER JOIN]
         │     │   Estimates: [row: 38042, cpu: 78497880.23, memory: 1339.23, network: 0.00, cost: 39258314.74]
         │     │   TotalTime: 611.208us (0.00%) [CPUTime: 611.208us]
         │     │   OutputRows: 73.730K (73730)
         │     │   PeakMemory: ?, AllocatedMemory: ?
         │     │   BuildTime: 187.740us
         │     │   ProbeTime: 403.174us
         │     │   EqJoinConjuncts: [215: d_week_seq = 286: d_week_seq]
         │     │   SubordinateOperators: 
         │     │       CHUNK_ACCUMULATE
         │     │       LOCAL_EXCHANGE [Passthrough]
         │     ├──<PROBE> SELECT (id=10) 
         │     │  │   Estimates: [row: 1187154, cpu: 0.00, memory: 0.00, network: 0.00, cost: 0.00]
         │     │  │   TotalTime: 35.451us (0.00%) [CPUTime: 35.451us]
         │     │  │   OutputRows: 10.706K (10706)
         │     │  │   Predicates: [spark_subtract(215: d_week_seq, 52, 0) IS NOT NULL]
         │     │  └──PROJECT (id=9) 
         │     │     │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │     │   TotalTime: 26.070us (0.00%) [CPUTime: 26.070us]
         │     │     │   OutputRows: 10.706K (10706)
         │     │     │   Expression: [9: ss_store_sk, 28: d_week_seq, 59: spark_sum, 60: spark_sum, ...]
         │     │     └──EXCHANGE (id=8) [SHUFFLE]
         │     │            Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │     │            TotalTime: 6.243ms (0.03%) [CPUTime: 3.349ms, NetworkTime: 2.894ms]
         │     │            OutputRows: 10.706K (10706)
         │     │            PeakMemory: ?, AllocatedMemory: ?
         │     │            RuntimeFilter: 52.924K (52924) -> 10.706K (10706) (79.77%)
         │     │            SubordinateOperators: 
         │     │                CHUNK_ACCUMULATE
         │     └──<BUILD> EXCHANGE (id=13) [BROADCAST]
         │            Estimates: [row: 334, cpu: 1339.23, memory: 1339.23, network: 1339.23, cost: 6696.16]
         │            TotalTime: 1.399ms (0.01%) [CPUTime: 145.221us, NetworkTime: 1.254ms]
         │            OutputRows: 365
         │            PeakMemory: ?, AllocatedMemory: ?
         └──<BUILD> EXCHANGE (id=17) [BROADCAST]
                Estimates: [row: 402, cpu: 8040.00, memory: 8040.00, network: 8040.00, cost: 36180.00]
                TotalTime: 1.543ms (0.01%) [CPUTime: 165.316us, NetworkTime: 1.378ms]
                OutputRows: 402
                PeakMemory: ?, AllocatedMemory: ?

Fragment 6
│   BackendNum: 1
│   InstancePeakMemoryUsage: 849.125 KB, InstanceAllocatedMemoryUsage: 1.614 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=17)
   │   PartitionType: UNPARTITIONED
   └──OLAP_SCAN (id=16) 
          Estimates: [row: 402, cpu: 8040.00, memory: 0.00, network: 0.00, cost: 4020.00]
          TotalTime: 1.176ms (0.01%) [CPUTime: 653.183us, ScanTime: 523.445us]
          OutputRows: 402
          Table: store
          SubordinateOperators: 
              NOOP
              OLAP_SCAN_PREPARE

Fragment 7
│   BackendNum: 1
│   InstancePeakMemoryUsage: 986.727 KB, InstanceAllocatedMemoryUsage: 2.284 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=13)
   │   PartitionType: UNPARTITIONED
   └──PROJECT (id=12) 
      │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
      │   TotalTime: 8.463us (0.00%) [CPUTime: 8.463us]
      │   OutputRows: 365
      │   Expression: [286: d_week_seq]
      └──OLAP_SCAN (id=11) 
             Estimates: [row: 334, cpu: 2678.46, memory: 0.00, network: 0.00, cost: 1339.23]
             TotalTime: 1.054ms (0.00%) [CPUTime: 678.508us, ScanTime: 376.410us]
             OutputRows: 365
             Table: date_dim
             SubordinateOperators: 
                 CHUNK_ACCUMULATE
                 NOOP
                 OLAP_SCAN_PREPARE

Fragment 8
│   BackendNum: 1
│   InstancePeakMemoryUsage: 328.205 MB, InstanceAllocatedMemoryUsage: 121.081 GB
│   PrepareTime: 4.809ms
└──MULTI_CAST_DATA_SINK (ids=[8, 21])
   │   PartitionType: RANDOM
   └──AGGREGATION (id=7) [finalize, merge]
      │   Estimates: [row: 1187154, cpu: 0.00, memory: 0.00, network: 0.00, cost: 17583660878.74]
      │   TotalTime: 1s277ms (5.97%) [CPUTime: 1s277ms]
      │   OutputRows: 52.924K (52924)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [spark_sum(65: spark_sum, 0), spark_sum(59: spark_sum, 0), ...]
      │   GroupingExprs: [28: d_week_seq, 9: ss_store_sk]
      │   SubordinateOperators: 
      │       MULTI_CAST_LOCAL_EXCHANGE
      └──EXCHANGE (id=6) [SHUFFLE]
             Estimates: [row: 1187154, cpu: 7576432.02, memory: 0.00, network: 0.00, cost: 17394250078.18]
             TotalTime: 14s859ms (69.43%) [CPUTime: 4s484ms, NetworkTime: 10s375ms]
             OutputRows: 182.581M (182580530)
             PeakMemory: ?, AllocatedMemory: ?
             Detail Timers: 
                 OverallTime: 4s528ms

Fragment 9
│   BackendNum: 1
│   InstancePeakMemoryUsage: 23.305 GB, InstanceAllocatedMemoryUsage: 159.999 GB
│   PrepareTime: 8.523ms
└──DATA_STREAM_SINK (id=6)
   │   PartitionType: HASH_PARTITIONED
   │   PartitionExprs: [28: d_week_seq, 9: ss_store_sk]
   └──AGGREGATION (id=5) [serialize, update]
      │   Estimates: [row: 1187154, cpu: 2393611016.11, memory: 7576432.02, network: 0.00, cost: 17390461862.17]
      │   TotalTime: 2s987ms (13.96%) [CPUTime: 2s987ms]
      │   OutputRows: 182.581M (182580530)
      │   PeakMemory: ?, AllocatedMemory: ?
      │   AggExprs: [spark_sum(58: case, 0), spark_sum(52: case, 0), ...]
      │   GroupingExprs: [28: d_week_seq, 9: ss_store_sk]
      │   SubordinateOperators: 
      │       LOCAL_EXCHANGE [Passthrough]
      └──PROJECT (id=4) 
         │   Estimates: [row: ?, cpu: ?, memory: ?, network: ?, cost: ?]
         │   TotalTime: 1s180ms (5.51%) [CPUTime: 1s180ms]
         │   OutputRows: 275.042M (275041999)
         │   Expression: [9: ss_store_sk, 28: d_week_seq, ...]
         └──HASH_JOIN (id=3) [BROADCAST, INNER JOIN]
            │   Estimates: [row: 276964282, cpu: 28139921544.60, memory: 1106171.00, network: 0.00, cost: 16178503490.07]
            │   TotalTime: 244.560ms (1.14%) [CPUTime: 244.560ms]
            │   OutputRows: 275.042M (275041999)
            │   PeakMemory: ?, AllocatedMemory: ?
            │   BuildTime: 3.126ms
            │   ProbeTime: 220.397ms
            │   EqJoinConjuncts: [3: ss_sold_date_sk = 24: d_date_sk]
            │   SubordinateOperators: 
            │       CHUNK_ACCUMULATE
            │       LOCAL_EXCHANGE [Passthrough]
            ├──<PROBE> OLAP_SCAN (id=0) 
            │      Estimates: [row: 275041999, cpu: 4202705212.54, memory: 0.00, network: 0.00, cost: 2101352606.27]
            │      TotalTime: 793.098ms (3.71%) [CPUTime: 128.385ms, ScanTime: 664.713ms]
            │      OutputRows: 275.042M (275041999)
            │      RuntimeFilter: 275.042M (275041999) -> 275.042M (275041999) (0.00%)
            │      Table: store_sales
            │      SubordinateOperators: 
            │          CHUNK_ACCUMULATE
            │          NOOP
            │          OLAP_SCAN_PREPARE
            └──<BUILD> EXCHANGE (id=2) [BROADCAST]
                   Estimates: [row: 73049, cpu: 1106171.00, memory: 1106171.00, network: 1106171.00, cost: 4977769.50]
                   TotalTime: 1.466ms (0.01%) [CPUTime: 298.749us, NetworkTime: 1.168ms]
                   OutputRows: 73.049K (73049)
                   PeakMemory: ?, AllocatedMemory: ?

Fragment 10
│   BackendNum: 1
│   InstancePeakMemoryUsage: 1.320 MB, InstanceAllocatedMemoryUsage: 8.309 MB
│   PrepareTime: ?
└──DATA_STREAM_SINK (id=2)
   │   PartitionType: UNPARTITIONED
   └──OLAP_SCAN (id=1) 
          Estimates: [row: 73049, cpu: 1106171.00, memory: 0.00, network: 0.00, cost: 553085.50]
          TotalTime: 1.548ms (0.01%) [CPUTime: 729.255us, ScanTime: 819.490us]
          OutputRows: 73.049K (73049)
          Table: date_dim
          SubordinateOperators: 
              CHUNK_ACCUMULATE
              NOOP
              OLAP_SCAN_PREPARE

rc=0 elapsed .227176006 s
