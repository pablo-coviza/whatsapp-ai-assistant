package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Un documento por negocio (id: el id del negocio) con el estado de su número: lastEventAt (la hora del último aviso de
 * Meta procesado, con la que se ignora un aviso reenviado más viejo), y, mientras esté desconectado, la desconexión: tipo,
 * motivo e iniciadoPor (los dos últimos solo si Meta los dijo) y at (la hora del aviso). Al reconectarse se quitan los
 * campos de la desconexión y el documento se queda con lastEventAt. Siempre expireAt. Sin ids de Meta ni teléfonos.
 * Caduca a los 90 días del último aviso: pasado ese plazo el negocio está dado de baja o se reconectó, y un documento
 * olvidado no debe callar al asistente para siempre. El TTL puede tardar hasta un día en borrar, y no hace falta
 * mirarlo: la desconexión existe mientras exista el documento con tipo, sea por unas horas más o menos.
 */
public class FirestoreAccountDisconnectionRepository implements AccountDisconnectionRepository {

    static final String ACCOUNT_DISCONNECTIONS = "account_disconnections";
    static final Duration RETENTION = Duration.ofDays(90);
    private static final String KIND = "tipo";
    private static final String REASON = "motivo";
    private static final String INITIATED_BY = "iniciadoPor";
    private static final String AT = "at";
    private static final String LAST_EVENT_AT = "lastEventAt";
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(10).build();

    private final Firestore firestore;

    public FirestoreAccountDisconnectionRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<AccountDisconnection> find(BusinessId business) {
        DocumentSnapshot doc = await(document(business).get());
        Timestamp at = doc.getTimestamp(AT);
        // Sin tipo no hay desconexión: el documento puede ser solo la hora del último aviso (tras reconectarse).
        if (!doc.exists() || at == null || doc.getString(KIND) == null) {
            return Optional.empty();
        }
        return Optional.of(new AccountDisconnection(
                parse(AccountKind.class, doc.getString(KIND), AccountKind.PARTNER_REMOVED),
                parse(DisconnectReason.class, doc.getString(REASON), null),
                parse(Initiator.class, doc.getString(INITIATED_BY), null),
                Instant.ofEpochSecond(at.getSeconds(), at.getNanos())));
    }

    @Override
    public boolean record(BusinessId business, AccountDisconnection disconnection) {
        Instant at = Instant.ofEpochSecond(disconnection.at().getEpochSecond());
        Map<String, Object> fields = new HashMap<>();
        fields.put(KIND, disconnection.kind().name());
        if (disconnection.reason() != null) {
            fields.put(REASON, disconnection.reason().name());
        }
        if (disconnection.initiatedBy() != null) {
            fields.put(INITIATED_BY, disconnection.initiatedBy().name());
        }
        fields.put(AT, timestamp(at));
        return writeUnlessStale(business, at, fields);
    }

    @Override
    public boolean reconnect(BusinessId business, Instant at) {
        return writeUnlessStale(business, Instant.ofEpochSecond(at.getEpochSecond()), new HashMap<>());
    }

    /**
     * Lee la hora del último aviso y escribe el documento entero (set sin merge: la última manda, y no se queda un motivo
     * de la desconexión anterior) en la misma transacción, salvo que at sea anterior.
     */
    private boolean writeUnlessStale(BusinessId business, Instant at, Map<String, Object> fields) {
        DocumentReference doc = document(business);
        fields.put(LAST_EVENT_AT, timestamp(at));
        fields.put("expireAt", timestamp(at.plus(RETENTION)));
        return await(firestore.runTransaction(transaction -> {
            DocumentSnapshot snapshot = transaction.get(doc).get();
            Timestamp last = snapshot.getTimestamp(LAST_EVENT_AT);
            if (last == null) {
                last = snapshot.getTimestamp(AT); // un documento de antes de lastEventAt
            }
            if (last != null && timestamp(at).compareTo(last) < 0) {
                return false;
            }
            transaction.set(doc, fields);
            return true;
        }, TRANSACTION_OPTIONS));
    }

    @Override
    public void clear(BusinessId business) {
        await(document(business).delete());
    }

    private DocumentReference document(BusinessId business) {
        return firestore.collection(ACCOUNT_DISCONNECTIONS).document(business.value());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }

    /** Un valor que esta versión no conoce (lo escribió otra) no tumba la lectura: se usa el que se da por defecto. */
    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
