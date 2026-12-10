package com.frauddetection.cluster_controller.orchestrator;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.api.model.apps.DeploymentList;
import io.fabric8.kubernetes.client.dsl.*;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KubernetesOrchestratorServiceImplTests {
    private KubernetesClient client;
    private KubernetesOrchestratorServiceImpl orchestrator;
    private RollableScalableResource<Deployment> resource;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        client = mock(KubernetesClient.class);
        AppsAPIGroupDSL apps = mock(AppsAPIGroupDSL.class);
        MixedOperation<Deployment, DeploymentList, RollableScalableResource<Deployment>> deployments = mock(MixedOperation.class);
        NonNamespaceOperation<Deployment, DeploymentList, RollableScalableResource<Deployment>> namespaced = mock(NonNamespaceOperation.class);
        resource = mock(RollableScalableResource.class);
        when(client.apps()).thenReturn(apps);
        when(apps.deployments()).thenReturn(deployments);
        when(deployments.inNamespace("test-workers")).thenReturn(namespaced);
        when(namespaced.withName("producer")).thenReturn(resource);
        orchestrator = new KubernetesOrchestratorServiceImpl(client, "test-workers");
        when(resource.get())
                .thenReturn(deployment(1, 1, 1, 2));
    }

    @Test
    void scalesUsingOnlyTheExplicitReadinessWait() {
        orchestrator.scaleService("producer", 3);
        verify(resource)
                .scale(3, false);
        verify(resource)
                .waitUntilCondition(any(), eq(30L), eq(TimeUnit.SECONDS));
    }

    @Test
    void scalingToZeroWaitsForPodsToStopAndControllerToObserveTheChange() {
        Predicate<Deployment> completed = completionCondition(0);
        assertFalse(completed.test(deployment(0, 2, 2, 2)));
        assertFalse(completed.test(deployment(0, 0, 0, 1)));
        assertTrue(completed.test(deployment(0, 0, 0, 2)));
    }

    @Test
    void scalingUpWaitsForReadyReplicasFromTheCurrentGeneration() {
        Predicate<Deployment> completed = completionCondition(3);
        assertFalse(completed.test(null));
        assertFalse(completed.test(new DeploymentBuilder().withNewSpec().withReplicas(3).endSpec().build()));
        assertFalse(completed.test(deployment(1, 1, 1, 2)));
        assertFalse(completed.test(deployment(3, 3, 1, 2)));
        assertFalse(completed.test(deployment(3, 3, 3, 1)));
        assertTrue(completed.test(deployment(3, 3, 3, 2)));
    }

    @Test
    void rejectsNegativeReplicaCountsBeforeCallingTheApi() {
        clearInvocations(client);
        assertThrows(IllegalArgumentException.class, () -> orchestrator.scaleService("producer", -1));
        verifyNoInteractions(client);
    }

    @Test
    void rejectsMissingDeployments() {
        when(resource.get())
                .thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> orchestrator.scaleService("producer", 1));
    }

    @Test
    void propagatesApiFailuresInsteadOfReportingSuccess() {
        when(resource.scale(2, false))
                .thenThrow(new KubernetesClientException("forbidden"));
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> orchestrator.scaleService("producer", 2));
        assertTrue(failure.getMessage().contains("forbidden"));
    }

    @Test
    void propagatesReadinessTimeoutsInsteadOfReportingSuccess() {
        when(resource.waitUntilCondition(any(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenThrow(new KubernetesClientException("Timed out waiting for ready replicas"));
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> orchestrator.scaleService("producer", 2));
        assertTrue(failure.getMessage().contains("Timed out"));
    }

    @Test
    void reportsMissingDeploymentsAsUnknownAndReadyDeploymentsAsHealthy() {
        when(resource.get()).thenReturn(null);
        assertEquals("UNKNOWN", orchestrator.getServiceStatus("producer"));
        assertEquals(0, orchestrator.getRunningCount("producer"));
        when(resource.get()).thenReturn(deployment(2, 2, 2, 2));
        assertEquals("HEALTHY", orchestrator.getServiceStatus("producer"));
        assertEquals(2, orchestrator.getRunningCount("producer"));
    }

    @Test
    void reportsUnreadyRequestedWorkersAsDegradedAndZeroDesiredAsStopped() {
        when(resource.get())
                .thenReturn(deployment(2, 2, 0, 2));
        assertEquals("DEGRADED", orchestrator.getServiceStatus("producer"));
        assertEquals(0, orchestrator.getRunningCount("producer"));
        when(resource.get())
                .thenReturn(deployment(0, 0, 0, 2));
        assertEquals("STOPPED", orchestrator.getServiceStatus("producer"));
    }

    @Test
    void closesTheApiClientOnShutdown() {
        orchestrator.close();
        verify(client).close();
    }

    private Predicate<Deployment> completionCondition(int replicas) {
        orchestrator.scaleService("producer", replicas);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Predicate<Deployment>> condition = ArgumentCaptor.forClass(Predicate.class);
        verify(resource)
                .waitUntilCondition(condition.capture(), eq(30L), eq(TimeUnit.SECONDS));
        return condition.getValue();
    }

    private Deployment deployment(int desired, int actual, int ready, long observedGeneration) {
        return new DeploymentBuilder()
                .withNewMetadata().withName("producer").withGeneration(2L).endMetadata()
                .withNewSpec().withReplicas(desired).endSpec()
                .withNewStatus().withReplicas(actual).withReadyReplicas(ready)
                .withObservedGeneration(observedGeneration).endStatus()
                .build();
    }
}
