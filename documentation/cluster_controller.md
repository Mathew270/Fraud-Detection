# Cluster Controller

The Java 17 Spring Boot controller handles `ScaleWorker`,
`UpdateSimulationConfig`, and `GetClusterHealth` gRPC calls on port `9095`.
The API Gateway translates the browser's HTTP/REST requests into these RPCs.

## Components and protocols

```mermaid
flowchart LR
    Browser -->|HTTP REST| Gateway[API Gateway]
    Gateway -->|gRPC :9095| RPC[ClusterServiceImpl]
    RPC --> Orchestrator[OrchestratorService]
    RPC --> Publisher[SimulationConfigPublisher]
    Orchestrator -->|docker profile| Docker[DockerOrchestratorServiceImpl]
    Orchestrator -->|kubernetes profile| K8s[KubernetesOrchestratorServiceImpl]
    Docker -->|Docker Compose CLI| Daemon[Host Docker daemon]
    K8s -->|HTTPS REST through Fabric8| API[Kubernetes API Server]
    Publisher -->|Persist and publish configuration| Redis
```

Kubernetes API requests use HTTPS/REST. gRPC is only used between the gateway
and this controller; the browser and Kubernetes API are not gRPC clients here.

| Component | Responsibility |
| :--- | :--- |
| `ClusterControllerApplication` | Starts Spring and the gRPC server |
| `ClusterServiceImpl` | Validates scaling requests and delegates all three RPCs |
| `OrchestratorService` | Defines scaling, replica counts, and service health |
| `DockerOrchestratorServiceImpl` | Executes Docker Compose commands with `ProcessBuilder` |
| `KubernetesOrchestratorServiceImpl` | Uses Fabric8 7.8.0 to scale and inspect Deployments |
| `RedisConfig` | Configures the Redis template |
| `SimulationConfigPublisher` | Saves `simulation:current-config` and publishes to `simulation-config` |

## Profiles and configuration

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `ORCHESTRATOR_PROFILE` | `docker` | Selects the orchestration implementation |
| `SPRING_PROFILES_ACTIVE` | Unset | Standard Spring override for the active profile |
| `KUBERNETES_NAMESPACE` | `default` | Namespace read and scaled by Fabric8 |
| `REDIS_HOST` | `redis` | Redis hostname (`bootRun` sets `localhost`) |
| `REDIS_PORT` | `6379` | Redis port |
| `COMPOSE_PROJECT_DIR` | `/app/project` | Compose project directory for the Docker profile |

`cluster.scalable-services` allows only `producer` and `fraud-detector`.
Negative replica counts are rejected. Health responses contain ready replicas;
an RPC-level health lookup failure returns `-1` replicas and `UNKNOWN`.

## Kubernetes scaling

The Kubernetes implementation is active with `@Profile("kubernetes")`.
`KubernetesClientBuilder` configures Fabric8; inside the Pod it uses the mounted
ServiceAccount token. The manifests provide the controller's Pod namespace via
the downward API.

For each scale request, the controller:

1. Checks the target Deployment exists and submits the requested scale through
   `deployments/scale`, without an additional Fabric8 scale wait.
2. Waits up to 30 seconds for Deployment status to reflect the current generation
   and requested desired count. This is a readiness timeout, not a total RPC deadline.
3. Requires enough ready replicas for nonzero targets. For zero, it waits for
   reported actual and ready replica counts to reach zero. It does not count
   terminating Pods individually.
4. Returns success after this condition passes. API failures or readiness
   timeouts become `success: false` responses through `ClusterServiceImpl`.

A timeout does not roll back the requested desired count; Kubernetes may
continue reconciling it. Inspect the Deployment before retrying.

Health is `STOPPED` when desired replicas are zero, `DEGRADED` when ready replicas
are below the desired count, `HEALTHY` when enough replicas are ready, and
`UNKNOWN` when the Deployment is missing. The client is closed on Spring service
shutdown with `@PreDestroy`.

`k8s/01-rbac.yaml` grants Deployment read/watch access and scaling access only
for the two worker names. The Kubernetes runtime image is
`cluster_controller/Dockerfile.k8s`; it needs neither Docker CLI nor a socket
mount. See [Kubernetes resources](kubernetes_resources.md) and the
[Minikube setup guide](kubernetes_migration.md).

## Docker Compose and local development

The default `docker` profile executes `docker compose up -d --scale ...` and
uses Compose output for health checks. The Compose runtime image installs the
Docker CLI and Compose plugin. Its service mounts `/var/run/docker.sock` and
the project directory so it can manage the host's Compose project.

For local development with Redis available on localhost:

```powershell
cd cluster_controller
.\gradlew.bat bootRun
```

The `bootRun` task sets the Compose project directory and `REDIS_HOST=localhost`.
For Kubernetes deployment, build `Dockerfile.k8s` and use the manifests instead;
those set `ORCHESTRATOR_PROFILE=kubernetes` and `REDIS_HOST=redis`.

## Tests and editor imports

`KubernetesOrchestratorServiceImplTests` covers request submission, readiness
conditions, stale generations, zero replicas, invalid input, missing Deployments,
API failures, wait failures, health, and client cleanup. These use mocked clients
and require no cluster. The application context test uses the Docker profile.

```powershell
cd cluster_controller
.\gradlew.bat test bootJar
```

If the editor reports `The import io.fabric8 cannot be resolved`, first run
`.\gradlew.bat compileJava --rerun-tasks`. If that succeeds, refresh the Java
language server's project model. See [testing and troubleshooting](testing.md).
