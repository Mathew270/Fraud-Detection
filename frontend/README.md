# Fraud Detection Dashboard

React and TypeScript dashboard for transaction and fraud-alert SSE feeds,
worker replica controls, and simulation settings. Node.js 22.12 or newer in the
22.x line is supported by the current frontend toolchain; CI uses Node.js 22.

## Development

Run from `frontend`:

```sh
npm ci
npm run dev
```

Vite serves the app at `http://localhost:5173` and proxies `/api` to the API
Gateway at `http://localhost:8090`. In the container, nginx serves the built app
and proxies `/api` to `api-gateway:8090`.

The frontend uses HTTP/REST for cluster controls and EventSource for SSE. The
gateway uses gRPC to reach the controller. With the Kubernetes profile, the
controller uses HTTPS/REST through Fabric8 to reach the Kubernetes API.

## Checks

```sh
npm test
npm run lint
npm run build
```

Use `npm run test:watch` during development. Vitest runs React Testing Library
hook and component tests under jsdom, mocking fetch and EventSource rather than
requiring backend services. Coverage includes API error messages, network and
HTTP failures, replica requests, bounded SSE buffers, reconnect backoff,
unmount cleanup, unknown replica counts, and restarting a worker from zero.

## Runtime behavior

The stream hooks own their EventSource connections and retry timers within an
effect. Retries use exponential backoff from one second to at most 30 seconds;
a successful connection resets the delay. Unmount closes connections and cancels
retries. The transaction and alert buffers retain at most 100 and 50 events.

Cluster controls poll health every five seconds after an initial deferred poll.
Scaling is disabled for unknown negative replica counts; zero replicas still
allows scaling up. The API hook checks both HTTP status and the backend
`success` field and stores backend failure messages in its error state.

See [testing](../documentation/testing.md) and
[controller behavior](../documentation/cluster_controller.md).
