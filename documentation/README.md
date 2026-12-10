# Documentation Index

This directory contains in-depth technical documentation for every service, worker, and infrastructure component in the **Distributed Fraud Detection Pipeline**.

For a quick-start guide and project overview, see the [main README](../README.md) at the project root.

---

## Contents

| Document | What it covers |
| :--- | :--- |
| [testing.md](./testing.md) | Local and CI checks, regression coverage, Java import troubleshooting, and live-cluster verification |
| [workers.md](./workers.md) | Python data-plane: `producer.py`, `fraud_detector.py`, `alert_consumer.py`, `redis_listener.py`, `transaction_generator.py`, `config.py` |
| [sse_stream.md](./sse_stream.md) | Java Spring WebFlux SSE proxy: Kafka consumers, Reactor Sinks, SSE endpoints, data models |
| [api_gateway.md](./api_gateway.md) | Java Spring Cloud Gateway: REST-to-gRPC translation, reactive reverse proxy, global CORS |
| [cluster_controller.md](./cluster_controller.md) | Java gRPC control plane: Docker and Kubernetes profiles, Fabric8 scaling, readiness checks, and health reporting |
| [monitoring.md](./monitoring.md) | Prometheus scrape config, DNS service discovery, Grafana provisioning, available metrics |
| [infrastructure.md](./infrastructure.md) | Docker Compose topology, Kafka KRaft setup, Redis roles, networking, port reference |
| [kubernetes_migration.md](./kubernetes_migration.md) | Minikube migration architecture, local image workflow, startup commands, and localhost access |
| [kubernetes_resources.md](./kubernetes_resources.md) | Kubernetes Deployments, Services, ConfigMaps, RBAC, controller scaling, and pod-based metrics scraping |
| [ARCHITECTURE_DECISIONS.md](./ARCHITECTURE_DECISIONS.md) | Full Architecture Decision Record (ADR) — why every major technology and pattern was chosen |

---

## System-Level Data Flow

```mermaid
flowchart TD
    TxGen[transaction_generator.py]
    Producer["producer.py × N replicas"]
    KafkaTx["Kafka: 'transactions' topic\n(keyed by user_id)"]
    FraudDet["fraud_detector.py × N replicas"]
    Redis["Redis\nuser:last_txn:{id}\nuser:txn_times:{id}"]
    KafkaAlerts["Kafka: 'fraud-alerts' topic"]
    DashAPI["sse_stream (Java)\nSSE streams"]
    AlertConsumer["alert_consumer.py\n(legacy stdout)"]
    Browser["Browser / Dashboard UI"]
    Gateway["api_gateway (Java)\nPort 8090"]
    ClusterCtrl["cluster_controller (Java gRPC)\nPort 9095"]
    RedisPubSub["Redis Pub/Sub\n'simulation-config' channel"]
    RedisListener["redis_listener.py\nin each producer"]
    DockerCompose["Docker Compose API via CLI"]
    KubernetesAPI["Kubernetes API Server"]
    Prometheus["Prometheus\nscrapes :8000, :8002, :9121"]
    Grafana["Grafana\nPort 3000"]

    TxGen -->|generate_transaction| Producer
    Producer -->|Kafka PRODUCE| KafkaTx
    KafkaTx --> FraudDet
    KafkaTx --> DashAPI
    Redis <-->|state read/write| FraudDet
    FraudDet -->|if fraud: Kafka PRODUCE| KafkaAlerts
    KafkaAlerts --> DashAPI
    KafkaAlerts --> AlertConsumer
    
    Browser -->|GET /api/sse/*\nPOST /api/cluster/*| Gateway
    Gateway -->|HTTP proxy| DashAPI
    Gateway -->|gRPC call| ClusterCtrl
    
    ClusterCtrl -->|UpdateSimulationConfig| RedisPubSub
    ClusterCtrl -->|docker profile: CLI| DockerCompose
    ClusterCtrl -->|kubernetes profile: HTTPS REST via Fabric8| KubernetesAPI
    RedisPubSub --> RedisListener

    Prometheus -->|PromQL| Grafana
    Producer -->|metrics :8000| Prometheus
    FraudDet -->|metrics :8002| Prometheus
```

---

## Conventions Used in These Docs

- **Service name** refers to the Docker Compose service or Kubernetes Deployment identifier (e.g., `producer`, `fraud-detector`)
- **Port (internal)** means accessible only within the `fraud-detection-net` Docker network
- **Port (host)** means mapped to `localhost` on your machine

> **Note on `ARCHITECTURE_DECISIONS.md`:**
> The canonical version lives at the project root ([`../ARCHITECTURE_DECISIONS.md`](../ARCHITECTURE_DECISIONS.md)) and is referenced by the main `README.md`. The copy here is for convenience when browsing documentation locally.

For Kubernetes networking and localhost access, see [kubernetes_resources.md](./kubernetes_resources.md).
