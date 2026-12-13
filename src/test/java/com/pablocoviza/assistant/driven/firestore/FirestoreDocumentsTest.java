package com.pablocoviza.assistant.driven.firestore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.firestore.v1.BatchGetDocumentsRequest;
import com.google.firestore.v1.BatchGetDocumentsResponse;
import com.google.firestore.v1.CommitRequest;
import com.google.firestore.v1.CommitResponse;
import com.google.firestore.v1.Document;
import com.google.firestore.v1.WriteResult;
import com.google.protobuf.Timestamp;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ServerCalls;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * createIfAbsent con el cliente real de Firestore contra un servidor gRPC local que contesta lo que diga cada
 * prueba: así se ve qué hace con una escritura abortada, que con el emulador solo sale a veces (el fallo del CI del
 * 12/12/2026: «Transaction lock timeout» cinco veces seguidas, con el documento ya creado por otro). Sin emulador.
 */
class FirestoreDocumentsTest {

    private static final String SERVICE = "google.firestore.v1.Firestore";
    private static final Timestamp NOW = Timestamp.newBuilder().setSeconds(1_797_100_000L).build();

    /** Cuántas escrituras se abortan antes de aceptar una. */
    private int abortedCommits;
    /** Si el documento ya está cuando se lee. */
    private boolean stored;
    /** Si la lectura falla. */
    private boolean readFails;
    private final AtomicInteger commits = new AtomicInteger();
    private final AtomicInteger reads = new AtomicInteger();

    private Server server;
    private Firestore firestore;

    @BeforeEach
    void start() throws IOException {
        MethodDescriptor<CommitRequest, CommitResponse> commit = MethodDescriptor
                .<CommitRequest, CommitResponse>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(SERVICE + "/Commit")
                .setRequestMarshaller(ProtoUtils.marshaller(CommitRequest.getDefaultInstance()))
                .setResponseMarshaller(ProtoUtils.marshaller(CommitResponse.getDefaultInstance()))
                .build();
        MethodDescriptor<BatchGetDocumentsRequest, BatchGetDocumentsResponse> batchGet = MethodDescriptor
                .<BatchGetDocumentsRequest, BatchGetDocumentsResponse>newBuilder()
                .setType(MethodDescriptor.MethodType.SERVER_STREAMING)
                .setFullMethodName(SERVICE + "/BatchGetDocuments")
                .setRequestMarshaller(ProtoUtils.marshaller(BatchGetDocumentsRequest.getDefaultInstance()))
                .setResponseMarshaller(ProtoUtils.marshaller(BatchGetDocumentsResponse.getDefaultInstance()))
                .build();
        server = ServerBuilder.forPort(0)
                .addService(ServerServiceDefinition.builder(SERVICE)
                        .addMethod(commit, ServerCalls.asyncUnaryCall((request, response) -> {
                            if (commits.incrementAndGet() <= abortedCommits) {
                                response.onError(Status.ABORTED.withDescription("Transaction lock timeout.")
                                        .asRuntimeException());
                                return;
                            }
                            response.onNext(CommitResponse.newBuilder().setCommitTime(NOW)
                                    .addWriteResults(WriteResult.newBuilder().setUpdateTime(NOW)).build());
                            response.onCompleted();
                        }))
                        .addMethod(batchGet, ServerCalls.asyncServerStreamingCall((request, response) -> {
                            reads.incrementAndGet();
                            if (readFails) {
                                response.onError(Status.PERMISSION_DENIED.asRuntimeException());
                                return;
                            }
                            String name = request.getDocuments(0);
                            BatchGetDocumentsResponse.Builder found = BatchGetDocumentsResponse.newBuilder()
                                    .setReadTime(NOW);
                            response.onNext(stored
                                    ? found.setFound(Document.newBuilder().setName(name).setCreateTime(NOW)
                                            .setUpdateTime(NOW)).build()
                                    : found.setMissing(name).build());
                            response.onCompleted();
                        }))
                        .build())
                .build()
                .start();
        firestore = FirestoreTimeouts.apply(FirestoreOptions.newBuilder()
                .setProjectId("asistente-test")
                .setEmulatorHost("127.0.0.1:" + server.getPort()))
                .build()
                .getService();
    }

    @AfterEach
    void stop() throws Exception {
        firestore.close();
        server.shutdownNow();
    }

    @Test
    void sinNadaQueLoImpidaLoCreaALaPrimera() {
        assertThat(FirestoreDocuments.createIfAbsent(doc(), Map.of("a", 1))).isTrue();

        assertThat(commits).hasValue(1);
        assertThat(reads).as("sin abortar no se lee").hasValue(0);
    }

    /** El fallo del CI: la escritura se aborta y el documento ya lo ha creado otro. No se vuelve a competir. */
    @Test
    void siSeAbortaYOtroYaLoHaCreadoDevuelveFalseSinReintentar() {
        abortedCommits = Integer.MAX_VALUE;
        stored = true;

        assertThat(FirestoreDocuments.createIfAbsent(doc(), Map.of("a", 1))).isFalse();

        assertThat(commits).as("una sola escritura: con el documento ya creado no se reintenta").hasValue(1);
    }

    @Test
    void siSeAbortaYNoEstaLoReintentaHastaCrearlo() {
        abortedCommits = 2;

        assertThat(FirestoreDocuments.createIfAbsent(doc(), Map.of("a", 1))).isTrue();

        assertThat(commits).hasValue(3);
        assertThat(reads).as("una lectura tras cada escritura abortada").hasValue(2);
    }

    @Test
    void siSeAbortaSiempreYNoEstaFallaAlAgotarLosIntentos() {
        abortedCommits = Integer.MAX_VALUE;

        assertThatThrownBy(() -> FirestoreDocuments.createIfAbsent(doc(), Map.of("a", 1)))
                .isInstanceOf(FirestoreAccessException.class);

        assertThat(commits).hasValue(FirestoreDocuments.MAX_ATTEMPTS);
    }

    /** Una lectura que falla no se toma por «ya está»: se sigue intentando crear. */
    @Test
    void siLaLecturaFallaSigueIntentandoCrearlo() {
        abortedCommits = 1;
        readFails = true;

        assertThat(FirestoreDocuments.createIfAbsent(doc(), Map.of("a", 1))).isTrue();

        assertThat(commits).hasValue(2);
    }

    private DocumentReference doc() {
        return firestore.collection("pruebas").document("documento");
    }
}
