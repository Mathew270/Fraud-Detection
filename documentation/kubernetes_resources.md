# Kubernetes Resource Guide

This guide explains the Kubernetes objects used by the Minikube version of the
fraud detection stack.

## Deployment

A Deployment tells Kubernetes how many replicas of a service should be running
and which container image should be used.

This project uses one Deployment per service:

| Deployment | Purpose |
| :--- | :--- |
| `producer` | Generates synthetic transactions and publishes them to Kafka |
| `fraud-detector` | Evaluates transactions and publishes fraud alerts |
| `sse-stream` | Streams Kafka transactions and alerts to the UI using SSE |
| `cluster-controller` | Handles gRPC control-plane requests |
| `api-gateway` | Proxies SSE routes and translates REST to gRPC |
| `dashboard-ui` | Serves the React application through nginx |
| `kafka` | Single-node local Kafka broker |
| `redis` | Ephemeral Redis state store |
| `redis-exporter` | Exposes Redis metrics for Prometheus |
| `prometheus` | Scrapes and stores metrics |
| `grafana` | Displays provisioned dashboards |

`producer` and `fraud-detector` are intentionally Deployments because they are
the services the UI scales. When the user clicks scale up/down, the Cluster
Controller changes their Deployment replica counts.

## Pod And Container Layout

This migration uses one main container per Pod.

That is the clearest fit for this system because each service has its own
lifecycle, logs, scaling behavior, network port, and failure mode. For example,
scaling producers should not also scale Redis or the API Gateway.

Multi-container Pods are best for sidecars that must live and die with one main
container. Examples are log shippers, local proxies, or helper agents. This
project does not need that pattern for the core services.

## Service

A Service gives Pods a stable DNS name and virtual IP. Pods are replaceable, but
Service names stay stable.

Examples:

- `api-gateway` reaches SSE through `http://sse-stream:8085`.
- `api-gateway` reaches the controller through `static://cluster-controller:9095`.
- Python workers reach Kafka through `kafka:9092`.
- Python workers and the controller reach Redis through `redis:6379`.
- Grafana reaches Prometheus through `http://prometheus:9090`.

All Services are `ClusterIP` because they only need to be reachable inside the
cluster. Browser access uses `kubectl port-forward` for `dashboard-ui` and
`grafana`.

## ConfigMap

A ConfigMap stores configuration files that should be mounted into Pods without
rebuilding images.

This project uses ConfigMaps for:

- Prometheus scrape configuration.
- Grafana Prometheus datasource provisioning.
- Grafana dashboard provider provisioning.
- Grafana dashboard JSON definitions.

That keeps the monitoring setup Kubernetes-native while preserving the same
Grafana/Prometheus behavior from Docker Compose.

## ServiceAccount And RBAC

The Cluster Controller needs permission to talk to the Kubernetes API server.
It does not use `kubectl`, Docker CLI, or the Docker socket. Instead, Kubernetes
mounts a ServiceAccount token into the Pod, and the Fabric8 client uses that
token for API calls.

The RBAC setup has three parts:

| Resource | Purpose |
| :--- | :--- |
| `ServiceAccount` | Identity used by the `cluster-controller` Pod |
| `Role` | Permissions granted inside the namespace |
| `RoleBinding` | Connects the Role to the ServiceAccount |

The controller can read Deployments so it can report service health. It can
scale only the worker Deployments through the `deployments/scale` subresource:

- `producer`
- `fraud-detector`

The application also keeps its own whitelist through `cluster.scalable-services`.
That gives two layers of protection: API-level validation and Kubernetes RBAC.

## Scaling completion and health

The API Gateway sends `ScaleWorker` to the controller over gRPC. Fabric8 then
updates `deployments/scale` over HTTPS/REST. Only `producer` and `fraud-detector`
are allowed by the scaling whitelist and RBAC resource names.

After submitting the scale update without Fabric8's additional scale wait, the
controller waits up to 30 seconds for its Deployment condition. This timeout
covers the readiness wait, not the total duration of all API requests.
The condition requires the requested desired count and status from the current
observed Deployment generation. For nonzero targets, ready replicas must reach
the requested count. For zero, reported actual and ready replicas must both be
zero (Kubernetes may omit zero-valued status counters). It does not inspect
terminating Pods individually. API errors and readiness timeouts are returned
as failed scaling operations.

Health uses desired and ready replicas: zero desired is `STOPPED`, fewer ready
than desired is `DEGRADED`, and enough ready replicas is `HEALTHY`. Missing
Deployments report `UNKNOWN`. The Fabric8 client closes when Spring destroys
the service.

See [testing.md](testing.md) for mocked API regression tests and live-cluster
checks. No HorizontalPodAutoscaler is configured; replica changes are requested
through the dashboard or Kubernetes tooling.

## Prometheus Pod Scraping

In Docker Compose, Prometheus used Docker DNS service discovery to find worker
replicas. In Kubernetes, Prometheus uses Kubernetes pod discovery.

The worker Pod templates include annotations:

```yaml
prometheus.io/scrape: "true"
prometheus.io/path: "/metrics"
prometheus.io/port: "8000"
```

Prometheus reads Pods from the Kubernetes API and uses those annotations to
build scrape targets. This means every producer and detector replica is scraped
directly.

Direct Pod scraping matters because counters are process-local. If Prometheus
scraped through a load-balanced Service, each scrape could hit a different Pod,
which would make counters look like they reset. Scraping Pods directly preserves
one time series per replica.

## Localhost Access

No Ingress is used in this Minikube branch. The local demo exposes only the two
browser-facing tools:

```powershell
kubectl port-forward svc/dashboard-ui 3001:80
kubectl port-forward svc/grafana 3000:3000
```

This keeps the deployment simple and reduces what needs to be explained in an
interview. Ingress can be added later if the project needs hostnames or path
routing through a single external entry point.
