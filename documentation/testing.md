# Testing and troubleshooting

Run commands from the repository root unless a different directory is shown.
Java services target Java 17. Frontend checks use Node.js 22 (22.12 or later).
Python worker tests require the worker runtime and test dependencies.

## Worker tests

Create an isolated environment rather than reusing a virtual environment copied
from another Python installation:

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r workers/requirements.txt -r workers/requirements-test.txt
.\.venv\Scripts\python.exe -m pytest workers --tb=short -q
```

If `.venv` already points to a missing interpreter, create a fresh directory
such as `.venv-check` and use that path in the commands. `.venv*` directories
are ignored by Git. Worker tests use mocks/fakeredis and require no live Kafka
or Redis services.

## Java builds and tests

```powershell
cd cluster_controller
.\gradlew.bat test bootJar
cd ../api_gateway
.\gradlew.bat test bootJar
cd ../sse_stream
.\gradlew.bat test bootJar
cd ..
```

On Linux/macOS, use `./gradlew` instead. The first build requires network access
for Gradle, Maven dependencies, and platform-specific Protobuf compiler binaries.
An up-to-date build does not prove those tools are cached for a forced rebuild;
omit `--offline` when a required compiler or dependency is missing.

Controller regression tests use mocked Fabric8 resources. They verify scaling
submission, current-generation readiness, scale-to-zero counters, invalid input,
missing Deployments, API/wait failures, health, and client shutdown. They do not
validate real ServiceAccount tokens or RBAC. The context smoke test uses the
Docker profile. SSE tests cover event serialization and deserialization.
The gateway currently has no Java test cases; its build still compiles its
controllers, DTOs, and generated gRPC stubs.

## Frontend tests, lint, and build

```powershell
cd frontend
npm ci
npm test
npm run lint
npm run build
cd ..
```

Vitest and React Testing Library run in jsdom. Fetch/EventSource mocks and fake
timers cover REST payloads and failure messages, HTTP/network errors, stream
buffer limits, retry backoff/reset, teardown, invalid replica counts, and scaling
from zero. `npm run test:watch` watches during development.

## Editor cannot resolve Fabric8

The dependency is declared in `cluster_controller/build.gradle`:

```groovy
implementation 'io.fabric8:kubernetes-client:7.8.0'
```

Run a real compile first:

```powershell
cd cluster_controller
.\gradlew.bat compileJava --rerun-tasks
```

If compilation fails, resolve its download or compiler error before changing
imports. If it passes while the editor reports `The import io.fabric8 cannot be
resolved`, run **Java: Clean Java Language Server Workspace** from the command
palette, confirm the restart, and allow the Gradle import to finish.

The tracked `.vscode/settings.json` enables the Gradle importer, wrapper use,
nested Gradle project discovery, and automatic Java build configuration updates.
It intentionally contains no machine-specific JDK paths. It does not include the
unrecognized `gradle.gradleWrapperProperties` setting.

## Configuration and live-cluster checks

```powershell
docker compose config --quiet
git diff --check
kubectl config current-context
kubectl get pods --request-timeout=10s
```

Use the [Minikube guide](kubernetes_migration.md) to build images and apply
manifests. With a running cluster, validate manifests with
`kubectl apply --dry-run=server -f k8s/`. This checks the API schema and admission
rules without deploying those resources.

After deployment, use the dashboard to scale a worker up and back down,
including zero. Confirm Deployment desired/ready counts, controller logs, and
Prometheus targets as replicas change. RBAC impersonation checks, when permitted
for the current user, include:

```powershell
kubectl auth can-i update deployments/scale --resource-name=producer --as=system:serviceaccount:default:cluster-controller
kubectl auth can-i update deployments/scale --resource-name=kafka --as=system:serviceaccount:default:cluster-controller
```

The first should return `yes`, the second `no`; substitute the namespace when
using a different one. No configured current context or an unreachable API server
means live verification has not run. Static YAML/JSON parsing and passing mocked
tests do not establish that the stack starts or that live RBAC permits scaling.

## Continuous integration

`.github/workflows/ci.yml` runs worker tests/syntax checks, Java builds/tests,
frontend tests/lint/build, Docker image builds (including `Dockerfile.k8s`), and
Compose validation for pushes and pull requests targeting `main`. Feature-branch
pushes alone do not trigger this workflow; open a pull request to `main` to run it.
