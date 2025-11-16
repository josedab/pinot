# ADR-0001: Apache Helix for Cluster Coordination

**Status:** Accepted
**Date:** 2015-03-10
**Deciders:** Pinot Core Team
**Technical Story:** Initial architecture design

## Context

Apache Pinot requires distributed cluster coordination to manage:
- Cluster membership and failure detection
- Resource assignment (segments to servers)
- State transitions (OFFLINE → ONLINE)
- Rebalancing when nodes join/leave
- Leader election for controllers

Requirements:
- Handle 1000+ servers and 100,000+ segments
- Sub-second failure detection
- Consistent state management across nodes
- Support for complex assignment strategies
- Integration with ZooKeeper

## Decision

Use Apache Helix as the cluster management framework.

Helix provides:
- **Automatic assignment**: Distributes resources (segments) to participants (servers)
- **Health monitoring**: Detects node failures via heartbeats
- **State machine**: Manages resource state transitions
- **Rebalancing**: Automatically rebalances on topology changes
- **Spectator support**: Allows brokers to observe cluster state

## Alternatives Considered

### Alternative 1: Custom ZooKeeper Solution

**Description:**
Build custom cluster management directly on ZooKeeper using watches and ephemeral nodes.

**Pros:**
- Full control over implementation
- No additional dependency
- Simpler mental model

**Cons:**
- Reinventing well-tested patterns
- Complex edge cases (split-brain, network partitions)
- Maintenance burden
- No rebalancing logic out-of-box

**Why rejected:**
Would require months of development and testing to reach Helix's maturity level.

### Alternative 2: Apache Curator

**Description:**
Use Curator's recipes for leader election and distributed locks.

**Pros:**
- Simpler than Helix
- Well-tested patterns
- Active community

**Cons:**
- No resource assignment framework
- No state machine support
- Would still need custom rebalancing
- Designed for simpler use cases

**Why rejected:**
Insufficient for complex multi-resource assignment needs.

### Alternative 3: Kubernetes-Native

**Description:**
Rely on Kubernetes for all orchestration (StatefulSets, Services).

**Pros:**
- Leverages modern infrastructure
- Automatic pod scheduling
- Health checks and restarts

**Cons:**
- Pinot predates widespread Kubernetes adoption
- Requires Kubernetes (many users deploy on bare metal/VMs)
- K8s scheduling too coarse for segment-level assignment
- Migration path unclear for existing deployments

**Why rejected:**
Too restrictive for deployment flexibility. Helix works on any infrastructure.

## Consequences

**Positive:**
- Proven cluster management at scale (LinkedIn, Uber, etc.)
- Automatic segment rebalancing saves operational overhead
- State machine handles complex transitions correctly
- Spectator pattern allows brokers to efficiently track routing
- Active community and good documentation

**Negative:**
- Additional dependency to maintain and upgrade
- Steeper learning curve for new contributors
- ZooKeeper dependency (Helix requires ZK)
- Occasional Helix bugs require upstream fixes
- Abstraction can be complex for simple use cases

**Neutral:**
- Must model Pinot concepts in Helix terminology:
  - Tables → Resources
  - Segments → Partitions
  - Servers → Participants
  - Controller → Spectator + Controller

## Implementation

**Helix Cluster Structure:**

```
Cluster: PinotCluster
├── Resources (Tables)
│   ├── myTable_OFFLINE (100 partitions/segments)
│   └── myTable_REALTIME (50 partitions/segments)
├── Participants (Servers)
│   ├── Server_192.168.1.1_8098
│   ├── Server_192.168.1.2_8098
│   └── Server_192.168.1.3_8098
├── Controller (Leader Election)
│   ├── Controller_192.168.1.10_9000 (LEADER)
│   └── Controller_192.168.1.11_9000 (STANDBY)
└── Spectators (Brokers)
    ├── Broker_192.168.1.20_8099
    └── Broker_192.168.1.21_8099
```

**Key Components:**

1. **PinotHelixResourceManager**: Main interface to Helix
2. **HelixManager**: Connection to cluster
3. **IdealState**: Desired segment assignment
4. **ExternalView**: Actual segment state on servers
5. **RoutingTableBuilder**: Converts ExternalView to query routing

**State Machine:**

```
OFFLINE → ONLINE → ONLINE → OFFLINE → DROPPED
          ↑        ↓
          └────────┘
          (ERROR state possible)
```

## Compliance

- All cluster state changes must go through Helix APIs
- No direct ZooKeeper writes for cluster state
- Use `PinotHelixResourceManager` for all cluster operations
- Document Helix concepts in developer guides

## References

- [Apache Helix Documentation](http://helix.apache.org/)
- [Helix at LinkedIn](https://engineering.linkedin.com/distributed-systems/apache-helix-building-distributed-system-easy)
- [Pinot Helix Integration](../components.md#helix-integration)

## Notes

**Migration Considerations:**
If we ever migrate away from Helix, the abstraction layer in `PinotHelixResourceManager` should minimize impact. The state model and assignment logic are the most coupled components.

**Helix Version:**
Started with 0.6.x, currently on 1.x. Upgrades require careful testing of state transitions.
