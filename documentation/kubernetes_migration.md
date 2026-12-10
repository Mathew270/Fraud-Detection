# Minikube Migration Guide

This guide explains how the Docker Compose fraud detection stack maps to a local
Minikube deployment. The goal is not to redesign the system; it is to run the
same services on Kubernetes so the project can demonstrate container
orchestration, service discovery, RBAC-based control, and Kubernetes-native
scaling.

## Architecture Overview

```mermaid
graph TD
    Browser["Browser / localhost"]

    subgraph Minikube["Minikube Kubernetes Cluster"]
        subgraph UI["Frontend"]
            Dashboard["dashboard-ui Deployment\nnginx + React\nService: dashboard-ui:80"]
        end

        subgraph API["Application Services"]
            Gateway["api-gateway Deployment\nSpring Gateway :8090\nService: api-gateway"]
            SSE["sse-stream Deployment\nSpring SSE :8085\nService: sse-stream"]
            Controller["cluster-controller Deployment\ngRPC :9095\nService: cluster-controller"]
        end

        subgraph Workers["Scalable Workers"]
            Producer["producer Deployment\nPython producer\nreplicas scalable\nmetrics :8000"]
            Detector["fraud-detector Deployment\nPython detector\nreplicas scalable\nmetrics :8002"]
        end

        subgraph Infra["State + Messaging"]
            Kafka["kafka Deployment\nsingle broker\nService: kafka:9092"]
            Redis["redis Deployment\nephemeral state\nService: redis:6379"]
        end

        subgraph Monitoring["Monitoring"]
            RedisExporter["redis-exporter Deployment\n:9121 metrics"]
            Prometheus["prometheus Deployment\nKubernetes pod discovery"]
            Grafana["grafana Deployment\nprovisioned dashboards\nService: grafana:3000"]
        end

        Dashboard -->|"/api/* proxy"| Gateway
        Gateway -->|"/api/sse/** HTTP"| SSE
        Gateway -->|"/api/cluster/** gRPC"| Controller

        Producer -->|"transactions topic"| Kafka
        Kafka -->|"transactions"| Detector
        Detector -->|"fraud-alerts topic"| Kafka
        Kafka -->|"transactions + fraud-alerts"| SSE

        Detector --> Redis
        Producer --> Redis
        Controller -->|"simulation-config Pub/Sub"| Redis

        Prometheus -->|"scrape annotated Pods"| Producer
        Prometheus -->|"scrape annotated Pods"| Detector
        Prometheus -->|"scrape redis-exporter"| RedisExporter
        Grafana --> Prometheus

        Controller -->|"patch Deployment replicas via RBAC"| K8sAPI["Kubernetes API Server"]
    end

    Browser -->|"kubectl port-forward svc/dashboard-ui 3001:80"| Dashboard
    Browser -->|"kubectl port-forward svc/grafana 3000:3000"| Grafana
```

## What Changed

Docker Compose previously created containers on one Docker network and exposed a
few ports to localhost. In Minikube, each service runs as a Kubernetes
Deployment, and each Deployment gets a ClusterIP Service so other Pods can reach
it by DNS name.

The application-level flow stays the same:

- `producer` generates transactions and writes them to Kafka.
- `fraud-detector` consumes transactions, reads/writes Redis state, and publishes alerts.
- `sse-stream` consumes Kafka topics and exposes Server-Sent Events.
- `api-gateway` proxies SSE routes and translates cluster-control REST calls to gRPC.
- `dashboard-ui` serves the React UI through nginx.
- `prometheus` scrapes metrics and `grafana` visualizes them.

The important control-plane change is the Cluster Controller. Under Docker
Compose, it used `docker compose up --scale`. In Kubernetes, it uses the
Kubernetes API to update Deployment replica counts.

## Local Setup

Install these tools:

- Docker Desktop
- Minikube
- kubectl

Start Minikube with Docker as the runtime:

```powershell
minikube start --driver=docker
kubectl config use-context minikube
```

You do not need Docker Hub or a remote registry for this branch. Build the
project images directly into Minikube:

```powershell
minikube image build -t fraud-detection-workers:local ./workers
minikube image build -t fraud-detection-sse-stream:local ./sse_stream
minikube image build -t fraud-detection-cluster-controller:local -f ./cluster_controller/Dockerfile.k8s ./cluster_controller
minikube image build -t fraud-detection-api-gateway:local ./api_gateway
minikube image build -t fraud-detection-dashboard-ui:local ./frontend
```

The Kubernetes manifests use those local tags with `imagePullPolicy: Never`, so
Kubernetes uses the images already present inside Minikube.

If a shell can reach `kubectl` but cannot find the `minikube` command, build the
images with Docker and load them into the Minikube node:

```powershell
docker buildx build --load --provenance=false -t fraud-detection-workers:local ./workers
docker buildx build --load --provenance=false -t fraud-detection-sse-stream:local ./sse_stream
docker buildx build --load --provenance=false -t fraud-detection-cluster-controller:local -f ./cluster_controller/Dockerfile.k8s ./cluster_controller
docker buildx build --load --provenance=false -t fraud-detection-api-gateway:local ./api_gateway
docker buildx build --load --provenance=false -t fraud-detection-dashboard-ui:local ./frontend

cmd /c "docker save fraud-detection-workers:local fraud-detection-sse-stream:local fraud-detection-cluster-controller:local fraud-detection-api-gateway:local fraud-detection-dashboard-ui:local | docker exec -i minikube docker load"
```

## Start The Stack

Apply all manifests:

```powershell
kubectl apply -f k8s/
```

Watch the Pods until they are running:

```powershell
kubectl get pods -w
```

Expose the Dashboard UI:

```powershell
kubectl port-forward svc/dashboard-ui 3001:80
```

Expose Grafana in a second terminal:

```powershell
kubectl port-forward svc/grafana 3000:3000
```

Optional Prometheus access:

```powershell
kubectl port-forward svc/prometheus 9090:9090
```

Open:

- Dashboard UI: <http://localhost:3001>
- Grafana: <http://localhost:3000>
- Prometheus: <http://localhost:9090>

Grafana login remains `admin` / `admin`.

## Interview Explanation

The migration replaces Docker Compose orchestration with Kubernetes primitives.
The services still communicate with the same logical names, but those names are
now Kubernetes Services instead of Docker DNS entries.

The Cluster Controller is the best Kubernetes-specific part to explain. It keeps
the existing gRPC API, but the implementation behind `OrchestratorService`
changes by Spring profile:

- `docker` profile: shell out to Docker Compose.
- `kubernetes` profile: call the Kubernetes API and patch worker Deployment replicas.

Prometheus still scrapes `/metrics`, but it now discovers Pods through the
Kubernetes API. Scraping Pods directly keeps per-replica metrics accurate when
workers scale up and down.

## Verification and troubleshooting

The gateway-to-controller connection uses gRPC. The controller-to-Kubernetes
connection uses HTTPS/REST through Fabric8, authorized by its ServiceAccount
and the rules in `k8s/01-rbac.yaml`.

Before applying manifests, verify `kubectl config current-context` points to the
intended cluster. With that cluster running, use
`kubectl apply --dry-run=server -f k8s/` to validate the manifests without deployment.

Scaling success waits for the current observed generation and ready replicas;
scale-to-zero waits for reported actual/ready counters to become zero. A
30-second readiness timeout reports failure but leaves the desired count set,
so Kubernetes may finish the operation later. See
[controller behavior](cluster_controller.md) and [testing](testing.md) for
regression tests, RBAC checks, and editor import troubleshooting.
