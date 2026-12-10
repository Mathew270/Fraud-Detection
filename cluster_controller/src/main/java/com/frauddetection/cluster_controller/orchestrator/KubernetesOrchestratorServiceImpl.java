package com.frauddetection.cluster_controller.orchestrator;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.KubernetesClientException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

// =============================================================================
// KubernetesOrchestratorServiceImpl - Kubernetes-Based Scaling Engine
//
// This class is active only under the "kubernetes" Spring profile. It replaces
// Docker Compose shell commands with direct Kubernetes API calls. In Minikube,
// the pod authenticates to the API server through its ServiceAccount token, and
// RBAC decides which Deployment operations are allowed.
// =============================================================================
@Service
@Profile("kubernetes")
public class KubernetesOrchestratorServiceImpl implements OrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(KubernetesOrchestratorServiceImpl.class);

    private final KubernetesClient client;

    @Value("${cluster.kubernetes.namespace:default}")
    private String namespace;

    public KubernetesOrchestratorServiceImpl() {
        this.client = new KubernetesClientBuilder().build();
    }

    KubernetesOrchestratorServiceImpl(KubernetesClient client, String namespace) {
        this.client = client;
        this.namespace = namespace;
    }

    @PreDestroy
    public void close() {
        client.close();
    }

    @Override
    public String scaleService(String serviceName, int replicas) {
        if (replicas < 0) {
            throw new IllegalArgumentException("Replica count must be >= 0");
        }
        log.info("Scaling Deployment '{}' to {} replicas in namespace '{}'", serviceName, replicas, namespace);

        if (getDeployment(serviceName) == null) {
            throw new IllegalArgumentException("Deployment '" + serviceName + "' was not found in namespace '" + namespace + "'");
        }

        try {
            client.apps()
                    .deployments()
                    .inNamespace(namespace)
                    .withName(serviceName)
                    .scale(replicas, false);

            client.apps()
                    .deployments()
                    .inNamespace(namespace)
                    .withName(serviceName)
                    .waitUntilCondition(
                            deployment -> hasReachedReplicaTarget(deployment, replicas),
                            30,
                            TimeUnit.SECONDS
                    );
        } catch (KubernetesClientException e) {
            throw new RuntimeException("Kubernetes API request failed: " + e.getMessage(), e);
        }

        return "Scaled " + serviceName + " Deployment to " + replicas + " replicas";
    }

    @Override
    public int getRunningCount(String serviceName) {
        Deployment deployment = getDeployment(serviceName);
        if (deployment == null || deployment.getStatus() == null || deployment.getStatus().getReadyReplicas() == null) {
            return 0;
        }
        return deployment.getStatus().getReadyReplicas();
    }

    @Override
    public String getServiceStatus(String serviceName) {
        Deployment deployment = getDeployment(serviceName);
        if (deployment == null || deployment.getSpec() == null) {
            return "UNKNOWN";
        }

        int desired = deployment.getSpec().getReplicas() == null ? 1 : deployment.getSpec().getReplicas();
        int ready = 0;
        if (deployment.getStatus() != null && deployment.getStatus().getReadyReplicas() != null) {
            ready = deployment.getStatus().getReadyReplicas();
        }

        if (desired == 0) {
            return "STOPPED";
        }
        if (ready < desired) {
            return "DEGRADED";
        }
        return "HEALTHY";
    }

    private Deployment getDeployment(String serviceName) {
        try {
            return client.apps()
                    .deployments()
                    .inNamespace(namespace)
                    .withName(serviceName)
                    .get();
        } catch (KubernetesClientException e) {
            throw new RuntimeException("Could not read Deployment '" + serviceName + "': " + e.getMessage(), e);
        }
    }

    private boolean hasReachedReplicaTarget(Deployment deployment, int replicas) {
        if (deployment == null || deployment.getSpec() == null) {
            return false;
        }

        int desired = deployment.getSpec().getReplicas() == null ? 1 : deployment.getSpec().getReplicas();
        if (desired != replicas || deployment.getStatus() == null) {
            return false;
        }
        Long generation = deployment.getMetadata() == null ? null : deployment.getMetadata().getGeneration();
        Long observedGeneration = deployment.getStatus().getObservedGeneration();
        if (generation != null && (observedGeneration == null || observedGeneration < generation)) {
            return false;
        }
        int ready = 0;
        if (deployment.getStatus() != null && deployment.getStatus().getReadyReplicas() != null) {
            ready = deployment.getStatus().getReadyReplicas();
        }

        if (replicas == 0) {
            Integer actual = deployment.getStatus().getReplicas();
            return (actual == null || actual == 0) && ready == 0;
        }
        return ready >= replicas;
    }
}
