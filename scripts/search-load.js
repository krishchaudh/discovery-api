import { check } from 'k6';
import execution from 'k6/execution';
import http from 'k6/http';

const baseUrl = __ENV.BASE_URL || 'http://127.0.0.1:8080';
const terms = [
  'the matrix', 'blade runner', 'alien', 'toy story', 'finding nemo', 'ratatouille',
  'inception', 'interstellar', 'the dark knight', 'the godfather', 'spirited away', 'shrek',
  'science fiction', 'spaceships', 'robots', 'animation', 'cartoons', 'adventure',
  'action thriller', 'romance', 'crime drama', 'detective', 'scary', 'funny',
];

const operation = `
  query Discover($query: String!) {
    search(query: $query, first: 10) {
      edges { cursor node { id name releaseYear description genres } }
      pageInfo { hasNextPage endCursor }
    }
  }
`;

export const options = {
  thresholds: { checks: ['rate==1'], http_req_failed: ['rate==0'] },
};

export default function () {
  const query = terms[execution.scenario.iterationInTest % terms.length];
  const response = http.post(
    baseUrl + '/graphql',
    JSON.stringify({ query: operation, variables: { query } }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  check(response, {
    'HTTP 200': (result) => result.status === 200,
    'GraphQL returns populated title edges without errors': (result) => {
      let payload;
      try {
        payload = result.json();
      } catch {
        return false;
      }
      const edges = payload.data?.search?.edges;
      return !payload.errors && edges?.length > 0 && edges.length <= 10
        && edges.every((edge) => edge.cursor && edge.node?.id && edge.node?.name);
    },
  });
}
