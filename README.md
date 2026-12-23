# Discovery API

A search and recommendation service built with Java 21, Spring Boot 3 and Spring for GraphQL. It combines keyword and feature-based ranking to search a catalog and build personalized rows. The demo catalog is 2,514 films from Wikidata.

## Run

Requires Docker with Compose v2. The API listens on localhost. PostgreSQL runs on the Compose network.

```bash
docker compose up --build --wait
```

Open [GraphiQL](http://localhost:8080/graphiql) or send requests to `POST /graphql`. Health and Prometheus metrics are at `/actuator/health` and `/actuator/prometheus`.

```graphql
{
  search(query: "the matrix", first: 3) {
    edges { cursor node { id name releaseYear genres } }
    pageInfo { hasNextPage endCursor }
  }
  personalizedRows(viewerId: "demo-scifi") {
    id
    label
    titles(first: 3) {
      edges { node { id name } }
      pageInfo { hasNextPage endCursor }
    }
  }
}
```

Pass the last `endCursor` as `after` on the same search. To continue a personalized row, call `personalizedRow(viewerId: "demo-scifi", rowId: "Q83495") { titles(first: 3, after: $cursor) { ... } }` within a query declaring `$cursor: String!`, using the returned row ID and cursor. `demo-family` and `demo-empty` are also available.

Run `mvn verify` with Java 21, Maven, and Docker. All 13 tests passed, including eight GraphQL integration tests. Testcontainers starts PostgreSQL and applies the same Flyway migrations used by Compose.

## Retrieval and delivery

- Lucene BM25 retrieves up to 100 candidates from title, genre, description and release year. A separate sparse cosine stage retrieves up to 100 candidates using weighted metadata terms and a small, explicit genre vocabulary. Weighted reciprocal rank fusion combines the lists. A deterministic reranker then promotes exact title, title prefix, and year matches.
- Each personalized row uses one of the viewer's two most recently watched films. It ranks by genre overlap and release-year proximity and excludes the viewer's entire watch history.
- PostgreSQL holds metadata and watch histories. A startup snapshot feeds the in-memory index. Spring GraphQL's DataLoader hydrates the selected title nodes in batched SQL queries. Caffeine caches rankings with size and TTL bounds. Opaque cursors bind a page position to its search or row and ordered results.
- The API validates inputs, limits GraphQL depth and complexity, and returns typed GraphQL errors for invalid input and missing resources. Prometheus exposes cache hit and miss counters, search ranking time, and SQL hydration batch timing and size.

## Load test

Local k6 benchmark, warm cache, on a single 4-vCPU VM. Not a production measurement.

On December 22, 2026, k6 v1.4.0 sent 20,903 GraphQL search requests at **696.6 requests/s**, with **14.21 ms p50**, **137.77 ms p99**, and zero HTTP or GraphQL errors.

The API, PostgreSQL 17.12, and k6 shared a 4-vCPU Intel Xeon cloud VM with 7.8 GiB RAM. The run used 16 concurrent virtual users for 30 seconds after 12 seconds of warm-up. It rotated through 24 queries and requested up to 10 fully hydrated title nodes per request. Prometheus recorded 20,903 ranking-cache hits, zero misses, and 20,903 PostgreSQL hydration batches during the measured interval.

```bash
k6 run --vus 16 --duration 12s scripts/search-load.js
k6 run --vus 16 --duration 30s --summary-trend-stats='avg,med,p(95),p(99),max' scripts/search-load.js
```

## Data and next steps

The snapshot contains structured [Wikidata data under CC0](https://www.wikidata.org/wiki/Wikidata:Licensing) retrieved December 22, 2026. It samples U.S. films with English Wikipedia pages and adds a small set of known titles for demos. The importer lives at `scripts/import_wikidata.py`. Flyway seeds the checked-in snapshot so startup makes no external data calls. Watch histories are synthetic. The service uses demo viewer IDs and has no authentication.

Next, measure BM25, feature retrieval, and reranking against judged queries using Recall@k and nDCG. Then benchmark cache misses and mixed search and personalization traffic. Before hosting the service with real viewers, add authentication and an index refresh workflow.
