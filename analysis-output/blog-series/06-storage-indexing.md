# Storage Layer and Indexing Deep Dive in Apache Pinot

**Analysis based on commit: `80062305e3adc0f822123fcc2e52e680be1f336d`**

## Introduction

Apache Pinot's storage layer is the foundation of its performance characteristics. Through a combination of columnar storage, dictionary encoding, compression, and a rich variety of specialized indexes, Pinot delivers fast queries even on massive datasets. This post explores the segment file format, storage strategies, and the nine index types that power Pinot's query engine.

## Segment File Format

A Pinot segment is a self-contained, immutable unit of table data stored in a columnar format.

### Physical Structure

```
segment_OFFLINE_myTable_0_20250116/
├── metadata.properties          # Segment metadata
├── index_map                    # Index file mappings
├── creation.meta               # Creation timestamp
├── columns/
│   ├── userId.fwd              # Forward index (dictionary-encoded)
│   ├── userId.dict             # Dictionary
│   ├── userId.inv              # Inverted index (optional)
│   ├── timestamp.fwd           # Forward index (raw)
│   ├── timestamp.range         # Range index (optional)
│   ├── country.fwd             # Forward index
│   ├── country.dict            # Dictionary
│   ├── country.inv             # Inverted index (optional)
│   ├── country.bloom           # Bloom filter (optional)
│   ├── description.fwd         # Forward index
│   ├── description.dict        # Dictionary
│   ├── description.txt         # Lucene text index (optional)
│   └── ...
└── star_tree/                  # Star-tree indexes (optional)
    ├── star_tree_index_0.dat
    └── star_tree_index_0.meta
```

### Metadata File (`metadata.properties`)

**Key Properties:**

```properties
segment.name=segment_OFFLINE_myTable_0_20250116
segment.table.name=myTable
segment.total.docs=1000000
segment.creation.time=1736985600000
segment.start.time=1640000000000
segment.end.time=1640086400000
segment.time.unit=MILLISECONDS
segment.index.version=v3

# Column metadata
column.userId.cardinality=50000
column.userId.dataType=INT
column.userId.totalDocs=1000000
column.userId.minValue=1
column.userId.maxValue=100000
column.userId.hasDictionary=true
column.userId.hasInvertedIndex=true

column.timestamp.cardinality=1000000
column.timestamp.dataType=LONG
column.timestamp.totalDocs=1000000
column.timestamp.minValue=1640000000000
column.timestamp.maxValue=1640086400000
column.timestamp.hasDictionary=false
column.timestamp.hasRangeIndex=true
column.timestamp.isSorted=true
```

**Purpose:**
- **Segment Pruning**: Min/max values enable skip without loading segment
- **Index Planning**: Query optimizer knows which indexes are available
- **Memory Estimation**: Cardinality guides memory allocation

## Column Storage Strategies

Pinot supports multiple storage strategies optimized for different data characteristics.

### 1. Dictionary-Encoded Columns

**Best for:** Low to medium cardinality (< 1M unique values)

**Structure:**

```
userId Column (cardinality: 50,000, docs: 1,000,000)

Dictionary (userId.dict):
┌─────┬────────┐
│ ID  │ Value  │
├─────┼────────┤
│  0  │  1001  │
│  1  │  1002  │
│  2  │  1005  │
│  3  │  1007  │
│ ... │  ...   │
│49999│ 99998  │
└─────┴────────┘

Forward Index (userId.fwd):
┌────────────────────────────┐
│ Document IDs → Dict IDs    │
├────────────────────────────┤
│ Doc 0: 5                   │
│ Doc 1: 12                  │
│ Doc 2: 5   (reused!)       │
│ Doc 3: 142                 │
│ ...                        │
└────────────────────────────┘
```

**Benefits:**
- **Compression**: Store small integers instead of large values
- **Comparison Speed**: Integer comparison faster than string/float
- **Inverted Index Compatibility**: Dict IDs map to doc IDs efficiently

**Implementation** ([`SegmentColumnarIndexCreator.java`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-segment-local/src/main/java/org/apache/pinot/segment/local/segment/creator/impl/SegmentColumnarIndexCreator.java)):

```java
public void indexRow(GenericRow row) {
  for (FieldSpec fieldSpec : _schema.getAllFieldSpecs()) {
    String columnName = fieldSpec.getName();
    Object value = row.getValue(columnName);

    if (hasDictionary(columnName)) {
      // Get or create dictionary ID
      int dictId = _dictionaries.get(columnName).indexOf(value);

      // Write dict ID to forward index
      _forwardIndexCreators.get(columnName).putDictId(dictId);

      // Update inverted index (if configured)
      if (_invertedIndexCreators.containsKey(columnName)) {
        _invertedIndexCreators.get(columnName)
            .add(dictId, _numDocsIndexed);
      }
    } else {
      // Raw value storage (no dictionary)
      _forwardIndexCreators.get(columnName).putRawValue(value);
    }
  }

  _numDocsIndexed++;
}
```

### 2. Raw Value Columns

**Best for:** High cardinality (> 1M unique values), sorted columns

**Structure:**

```
timestamp Column (raw storage, sorted)

Forward Index (timestamp.fwd):
┌────────────────────────────┐
│ Document IDs → Raw Values  │
├────────────────────────────┤
│ Doc 0: 1640000000000       │
│ Doc 1: 1640000001234       │
│ Doc 2: 1640000002456       │
│ Doc 3: 1640000003789       │
│ ...                        │
└────────────────────────────┘
```

**Benefits:**
- **No Dictionary Overhead**: Saves memory for high-cardinality columns
- **Sorted Index Optimization**: Binary search on sorted columns
- **Range Query Efficiency**: Direct value comparison

### 3. Multi-Value Columns

**Best for:** Array-valued columns (e.g., tags, categories)

**Structure:**

```
tags Column (multi-value)

Dictionary (tags.dict):
┌─────┬───────────┐
│ ID  │  Value    │
├─────┼───────────┤
│  0  │ "sports"  │
│  1  │ "news"    │
│  2  │ "tech"    │
│  3  │ "weather" │
└─────┴───────────┘

Forward Index (tags.fwd):
┌──────────────────────────────────────┐
│ Document IDs → Dict ID Arrays        │
├──────────────────────────────────────┤
│ Doc 0: [0, 1]       (sports, news)   │
│ Doc 1: [2]          (tech)           │
│ Doc 2: [0, 1, 2]    (sports, news, tech)
│ Doc 3: [3]          (weather)        │
│ ...                                  │
└──────────────────────────────────────┘

Metadata (number of values per doc):
[2, 1, 3, 1, ...]
```

**Query Support:**
```sql
-- ANY match
SELECT * FROM articles WHERE tags = 'sports'
-- Returns Doc 0, 2 (contains 'sports')

-- ALL match
SELECT * FROM articles WHERE tags IN ('sports', 'news')
-- Returns Doc 0, 2 (contains both)
```

## Forward Index Types

Forward indexes map document IDs to values (or dictionary IDs).

### 1. Fixed-Bit-Length Encoding

**When:** Dictionary size ≤ 2^N for small N

**Example:** 50,000 unique values requires 16 bits (2^16 = 65,536)

```java
// 1,000,000 docs × 16 bits = 2 MB (vs 4 MB for integers)

public class FixedBitIntReaderWriter {
  private final int _numBitsPerValue;
  private final PinotDataBuffer _buffer;

  public int read(int docId) {
    long bitOffset = (long) docId * _numBitsPerValue;
    int byteOffset = (int) (bitOffset / 8);
    int bitOffsetInByte = (int) (bitOffset % 8);

    // Read across byte boundaries if necessary
    int value = 0;
    int bitsRead = 0;

    while (bitsRead < _numBitsPerValue) {
      int bitsToRead = Math.min(8 - bitOffsetInByte, _numBitsPerValue - bitsRead);
      int mask = (1 << bitsToRead) - 1;

      int byteValue = _buffer.getByte(byteOffset) & 0xFF;
      int bits = (byteValue >> bitOffsetInByte) & mask;

      value |= bits << bitsRead;

      bitsRead += bitsToRead;
      byteOffset++;
      bitOffsetInByte = 0;
    }

    return value;
  }
}
```

**Savings Example:**
- 4-bit encoding: 2^4 = 16 values → 4 bytes per 32 docs (vs 128 bytes)
- 8-bit encoding: 2^8 = 256 values → 1 byte per doc (vs 4 bytes)
- 16-bit encoding: 2^16 = 65K values → 2 bytes per doc (vs 4 bytes)

### 2. Variable-Byte Encoding

**When:** Values have wide range but most are small

**Example:** IDs from 1 to 10,000,000 (but 90% < 1000)

```
Standard Integer (4 bytes each):
[0x00, 0x00, 0x00, 0x05]  → 5
[0x00, 0x00, 0x03, 0xE8]  → 1000
[0x00, 0x98, 0x96, 0x80]  → 10,000,000

Variable-Byte Encoding:
[0x05]                    → 5         (1 byte)
[0x87, 0xE8]              → 1000      (2 bytes)
[0x84, 0xCA, 0xD2, 0x80]  → 10,000,000 (4 bytes)
```

**Encoding Rules:**
- High bit = continuation flag (1 = more bytes follow)
- Low 7 bits = data

**Average:** 1-2 bytes per value vs 4 bytes (50-75% reduction)

### 3. Sorted Forward Index

**When:** Column is sorted (often time columns)

**Structure:**

```
Sorted timestamp Column:
┌────────────────────────────┐
│ Sorted Values (raw)        │
├────────────────────────────┤
│ 1640000000000              │
│ 1640000001234              │
│ 1640000002456              │
│ 1640000003789              │
│ ...                        │
└────────────────────────────┘

No index needed!
Binary search: O(log n)
```

**Query Optimization:**

```sql
SELECT * FROM events WHERE timestamp BETWEEN 1640000000000 AND 1640001000000
```

**Execution:**
1. Binary search for lower bound: `O(log n)`
2. Binary search for upper bound: `O(log n)`
3. Return doc range: `[docId1, docId2]`

**vs Unsorted:** Would require full scan or inverted index.

## Inverted Index

Maps values (or dictionary IDs) to document IDs—the inverse of forward index.

### Structure

```
country Column Inverted Index:

Dictionary:
┌─────┬────────┐
│ ID  │ Value  │
├─────┼────────┤
│  0  │ "US"   │
│  1  │ "UK"   │
│  2  │ "DE"   │
└─────┴────────┘

Inverted Index (country.inv):
┌────────┬─────────────────────────────────────┐
│Dict ID │  Document IDs (RoaringBitmap)       │
├────────┼─────────────────────────────────────┤
│   0    │  {0, 5, 7, 12, 15, 18, ...}         │
│   1    │  {1, 3, 9, 14, 20, ...}             │
│   2    │  {2, 4, 6, 8, 10, 11, ...}          │
└────────┴─────────────────────────────────────┘
```

### Query Execution

```sql
SELECT * FROM users WHERE country = 'US'
```

**Steps:**
1. Look up 'US' in dictionary → Dict ID 0
2. Look up Dict ID 0 in inverted index → Bitmap {0, 5, 7, 12, ...}
3. Return bitmap (used by downstream operators)

**Complexity:** `O(1)` lookup vs `O(n)` scan

### RoaringBitmap Implementation

Pinot uses **RoaringBitmap** for space-efficient bitmap storage.

**Compression:**

```
Sparse bitmap (< 4096 values):
  Store as sorted array: [5, 12, 67, 142, ...]

Dense bitmap (≥ 4096 values):
  Store as bitset: 0b0100100...

Run-length encoding (long consecutive ranges):
  Store as ranges: [(100, 1000), (5000, 6000), ...]
```

**Example:**

```
Document IDs: {0, 5, 7, 12, 15, 100, 101, 102, ..., 200}

Uncompressed: 201 bits = 26 bytes
RoaringBitmap: ~15 bytes (array of 6 + run of 101)
```

### Bitmap Operations

```java
// Intersection (AND): country='US' AND age>18
RoaringBitmap usUsers = invertedIndex.get("US");
RoaringBitmap adults = rangeIndex.get("age", 18, Integer.MAX_VALUE);
RoaringBitmap result = RoaringBitmap.and(usUsers, adults);

// Union (OR): country='US' OR country='UK'
RoaringBitmap usUsers = invertedIndex.get("US");
RoaringBitmap ukUsers = invertedIndex.get("UK");
RoaringBitmap result = RoaringBitmap.or(usUsers, ukUsers);

// Difference (NOT): country='US' AND NOT state='CA'
RoaringBitmap usUsers = invertedIndex.get("US");
RoaringBitmap caUsers = invertedIndex.get("CA");
RoaringBitmap result = RoaringBitmap.andNot(usUsers, caUsers);
```

**Performance:** Bitmap operations are highly optimized (SIMD-friendly).

## Range Index

Optimizes range queries on numeric/sorted columns.

### Structure (Tree-Based)

```
age Column Range Index:

Range Tree:
           [0, 100]
          /        \
    [0, 50]        [51, 100]
    /    \          /      \
[0,25] [26,50] [51,75] [76,100]
  ↓      ↓       ↓        ↓
{docs} {docs}  {docs}   {docs}
```

### Query Execution

```sql
SELECT * FROM users WHERE age BETWEEN 18 AND 35
```

**Steps:**
1. Tree traversal to find overlapping ranges: [0,25], [26,50]
2. Union document IDs from matching ranges
3. Filter exact boundaries (18-35 within [0,50])

**Complexity:** `O(log n)` vs `O(n)` scan

## Text Index (Lucene-Based)

Full-text search using Apache Lucene.

### Structure

```
description Column Text Index:

Lucene Index (description.txt/):
├── _0.cfs              # Compound file (contains all index data)
├── _0.cfe              # Compound file entries
├── segments_1          # Segment metadata
└── write.lock          # Write lock

Inverted Index (inside Lucene):
┌──────────┬─────────────────────────────┐
│  Term    │  Document IDs + Positions   │
├──────────┼─────────────────────────────┤
│ "apache" │ {0@[5], 12@[0], 45@[8], ...}│
│ "pinot"  │ {0@[6], 12@[1], 45@[9], ...}│
│ "fast"   │ {3@[2], 15@[4], ...}        │
└──────────┴─────────────────────────────┘
```

### Query Support

```sql
-- Term query
SELECT * FROM docs WHERE TEXT_MATCH(description, 'apache')

-- Phrase query
SELECT * FROM docs WHERE TEXT_MATCH(description, '"apache pinot"')

-- Boolean query
SELECT * FROM docs WHERE TEXT_MATCH(description, 'apache AND pinot')

-- Wildcard query
SELECT * FROM docs WHERE TEXT_MATCH(description, 'apa*')

-- Regex query
SELECT * FROM docs WHERE TEXT_MATCH(description, '/ap[a-z]+/')
```

**Features:**
- Tokenization (word splitting)
- Stemming ("running" → "run")
- Stop word removal ("the", "a")
- Scoring (relevance ranking)

## Bloom Filter

Probabilistic membership test for negative lookups.

### Structure

```
email Column Bloom Filter (1M docs):

Bit Array (10 million bits = 1.25 MB):
[0, 1, 0, 0, 1, 1, 0, 1, 0, 0, 1, ...]

Hash Functions: 3 (k=3 for ~1% false positive rate)
```

### Query Execution

```sql
SELECT * FROM users WHERE email = 'alice@example.com'
```

**Bloom Filter Check:**
1. Hash 'alice@example.com' with 3 hash functions
2. Check bits at positions [h1, h2, h3]
3. If **ANY bit is 0** → value definitely NOT in segment (skip segment!)
4. If **ALL bits are 1** → value **might** be in segment (load and check)

**False Positive Rate:** ~1% (configurable)

**Use Case:** Skip segments that definitely don't contain value

```
Query: email = 'rare@example.com'

Segment 1: Bloom filter says "definitely NOT present" → SKIP
Segment 2: Bloom filter says "might be present" → LOAD and SCAN
Segment 3: Bloom filter says "definitely NOT present" → SKIP
```

**Savings:** Avoid loading 2 of 3 segments (67% reduction)

## Star-Tree Index

Pre-aggregated data structure for OLAP queries.

### Concept

**Problem:** `GROUP BY` on billions of rows is slow.

**Solution:** Pre-compute aggregations for common dimension combinations.

### Structure

```
Raw Data (sales table):
┌─────────┬─────────┬────────┬─────────┐
│ Country │  State  │  City  │ Revenue │
├─────────┼─────────┼────────┼─────────┤
│   US    │   CA    │   SF   │   100   │
│   US    │   CA    │   LA   │   200   │
│   US    │   NY    │   NYC  │   150   │
│   UK    │   ENG   │   LON  │   300   │
└─────────┴─────────┴────────┴─────────┘

Star-Tree (pre-aggregated):
┌─────────┬─────────┬────────┬────────────────┐
│ Country │  State  │  City  │ SUM(Revenue)   │
├─────────┼─────────┼────────┼────────────────┤
│   US    │   CA    │   SF   │      100       │
│   US    │   CA    │   LA   │      200       │
│   US    │   CA    │   *    │      300       │  ← Rollup
│   US    │   NY    │   NYC  │      150       │
│   US    │   NY    │   *    │      150       │  ← Rollup
│   US    │   *     │   *    │      450       │  ← Rollup
│   UK    │   ENG   │   LON  │      300       │
│   UK    │   ENG   │   *    │      300       │  ← Rollup
│   UK    │   *     │   *    │      300       │  ← Rollup
│   *     │   *     │   *    │      750       │  ← Rollup
└─────────┴─────────┴────────┴────────────────┘
```

**Star (`*`)**: Aggregated across that dimension

### Query Execution

```sql
SELECT Country, SUM(Revenue)
FROM sales
GROUP BY Country
```

**Without Star-Tree:**
1. Scan 4 rows
2. Group by Country
3. Sum Revenue
4. Result: {US: 450, UK: 300}

**With Star-Tree:**
1. Find rows where State=*, City=* (pre-aggregated at Country level)
2. Return: {US: 450, UK: 300}
3. **No aggregation needed!**

**Speedup:** 10-100x for common GROUP BY patterns

### Trade-offs

**Pros:**
- Extremely fast for pre-aggregated queries
- Reduces query latency from seconds to milliseconds

**Cons:**
- Increases segment size (2-5x depending on dimensions)
- Longer segment build time
- Only helps specific query patterns

## JSON Index

Optimizes queries on JSON fields.

### Structure

```
attributes Column (JSON):

Raw Data:
┌──────┬───────────────────────────────────────┐
│ Doc  │  JSON Value                           │
├──────┼───────────────────────────────────────┤
│  0   │  {"user": "alice", "age": 30}         │
│  1   │  {"user": "bob", "age": 25}           │
│  2   │  {"user": "charlie", "age": 30}       │
└──────┴───────────────────────────────────────┘

JSON Index (attributes.json):
┌──────────────┬─────────────────────────────┐
│  JSON Path   │  Value → Document IDs       │
├──────────────┼─────────────────────────────┤
│ $.user       │ "alice" → {0}               │
│              │ "bob" → {1}                 │
│              │ "charlie" → {2}             │
├──────────────┼─────────────────────────────┤
│ $.age        │ 25 → {1}                    │
│              │ 30 → {0, 2}                 │
└──────────────┴─────────────────────────────┘
```

### Query Execution

```sql
SELECT * FROM users WHERE JSON_EXTRACT_SCALAR(attributes, '$.age', 'INT') = 30
```

**Steps:**
1. Parse JSON path: `$.age`
2. Look up value `30` in JSON index for path `$.age`
3. Return bitmap: {0, 2}

**vs Full Scan:** Parse JSON for every document (expensive!)

## Geospatial Index (H3)

Spatial queries using Uber's H3 hexagonal grid.

### Concept

**H3:** Hierarchical hexagonal grid system

```
Level 0: ~1000 km hexagons (earth coverage)
Level 5: ~10 km hexagons
Level 9: ~100 m hexagons
Level 15: ~1 m hexagons
```

### Structure

```
location Column (lat/lon pairs):

H3 Index (location.h3):
┌────────────────┬─────────────────────────┐
│  H3 Cell ID    │  Document IDs           │
├────────────────┼─────────────────────────┤
│ 8928308280fffff│ {0, 5, 12}              │
│ 8928308281fffff│ {3, 7}                  │
│ 8928308282fffff│ {1, 9, 15}              │
└────────────────┴─────────────────────────┘
```

### Query Execution

```sql
SELECT * FROM events
WHERE ST_WITHIN(location, 'POLYGON((lat1 lon1, lat2 lon2, ...))')
```

**Steps:**
1. Convert polygon to H3 cells at appropriate resolution
2. Query H3 index for matching cells
3. Union document IDs from all cells
4. (Optional) Exact polygon check for boundary documents

**Speedup:** 100-1000x vs full lat/lon distance calculations

## Vector Index (HNSW)

Similarity search for ML embeddings.

### Structure

**HNSW (Hierarchical Navigable Small World):**

```
Embedding Column (512-dim vectors):

HNSW Graph (multilayer):
Layer 2: [A] ←→ [B]
         ↓       ↓
Layer 1: [A] ←→ [C] ←→ [B] ←→ [D]
         ↓       ↓       ↓       ↓
Layer 0: [A] ←→ [E] ←→ [C] ←→ [F] ←→ [B] ←→ [G] ←→ [D] ←→ [H]

Each node = document with vector
Edges = k-nearest neighbors
```

### Query Execution

```sql
SELECT * FROM products
WHERE VECTOR_SIMILARITY(embedding, <query_vector>) > 0.8
ORDER BY VECTOR_SIMILARITY(embedding, <query_vector>) DESC
LIMIT 10
```

**Steps:**
1. Start at top layer entry point
2. Greedily navigate to nearest neighbor
3. Descend to next layer
4. Repeat until bottom layer
5. Return k-nearest neighbors

**Complexity:** `O(log n)` vs `O(n)` brute force

## Index Selection Strategy

Pinot's query optimizer automatically selects the best index:

```
Query: WHERE country = 'US'
Available indexes: Inverted, Bloom Filter

Decision: Use Inverted Index (exact match)

---

Query: WHERE country != 'US'
Available indexes: Inverted, Bloom Filter

Decision: Use Bloom Filter + Scan (negative lookup)

---

Query: WHERE timestamp BETWEEN 1640000000 AND 1641000000
Available indexes: Range, Sorted

Decision: Use Sorted Index (binary search if sorted)
         OR Range Index (tree traversal if unsorted)

---

Query: WHERE description LIKE '%apache%'
Available indexes: Text (Lucene)

Decision: Use Text Index (Lucene wildcard query)

---

Query: WHERE email = 'rare@example.com'
Available indexes: Bloom Filter, Inverted

Decision:
  1. Check Bloom Filter (segment-level)
  2. If pass, use Inverted Index (doc-level)
```

## Key Takeaways

1. **Columnar Storage**: Each column stored separately for efficient OLAP access.

2. **Dictionary Encoding**: Compresses low-cardinality columns and speeds up comparisons.

3. **Multiple Forward Index Types**: Fixed-bit, variable-byte, sorted—optimized for data characteristics.

4. **Inverted Index**: O(1) equality lookups via RoaringBitmap.

5. **Range Index**: O(log n) range queries on numeric columns.

6. **Text Index**: Full-text search powered by Apache Lucene.

7. **Bloom Filter**: Probabilistic skip for segments without matching values.

8. **Star-Tree**: Pre-aggregated OLAP cube for 10-100x GROUP BY speedup.

9. **JSON Index**: Path-based indexing for semi-structured data.

10. **Geospatial & Vector**: Specialized indexes for location and ML use cases.

## What's Next?

In the final post of this series, we'll explore Pinot's real-time ingestion architecture—from stream consumption to segment completion, and the challenges of maintaining consistency across distributed replicas.

## Further Reading

- [Pinot Indexing Guide](https://docs.pinot.apache.org/basics/indexing)
- [RoaringBitmap](https://roaringbitmap.org/)
- [Apache Lucene](https://lucene.apache.org/)
- [H3 Geospatial Index](https://h3geo.org/)

---

*This analysis is based on Apache Pinot commit `80062305e3adc0f822123fcc2e52e680be1f336d`. Code references link to the specific commit for stability.*
