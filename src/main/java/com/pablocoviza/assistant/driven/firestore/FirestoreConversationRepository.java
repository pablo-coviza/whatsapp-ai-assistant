package com.pablocoviza.assistant.driven.firestore;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.TransactionOptions;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.ConversationTurn.Speaker;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * La memoria de 24 h: un documento por negocio y contacto (id: negocio_seudónimo) con los últimos turnos, cada
 * texto cifrado con TextCipher, y expireAt para la política de caducidad de Firestore. Ni teléfono, ni wamid, ni
 * texto en claro. El TTL puede tardar hasta un día en borrar: por eso quien lee filtra por la hora de cada turno. Un
 * turno que no se puede descifrar (clave cambiada, documento alterado) se salta.
 */
public class FirestoreConversationRepository implements ConversationRepository {

    static final String CONVERSATIONS = "conversations";
    private static final String TURNS = "turns";
    private static final String SPEAKER = "de";
    private static final String TEXT = "texto";
    private static final String VOICE = "voz";
    private static final String AT = "en";
    private static final TransactionOptions TRANSACTION_OPTIONS =
            TransactionOptions.createReadWriteOptionsBuilder().setNumberOfAttempts(10).build();

    private final Firestore firestore;
    private final TextCipher cipher;

    public FirestoreConversationRepository(Firestore firestore, TextCipher cipher) {
        this.firestore = firestore;
        this.cipher = cipher;
    }

    @Override
    public List<ConversationTurn> recent(BusinessId business, ContactPseudonym contact, Instant since) {
        DocumentSnapshot snapshot = FirestoreUsageRepository.await(document(business, contact).get());
        List<ConversationTurn> turns = new ArrayList<>();
        for (Map<String, Object> stored : storedTurns(snapshot)) {
            Timestamp at = (Timestamp) stored.get(AT);
            if (at == null || instant(at).isBefore(since)) {
                continue;
            }
            Speaker speaker = "cliente".equals(stored.get(SPEAKER)) ? Speaker.CLIENTE : Speaker.ASISTENTE;
            cipher.decrypt((String) stored.get(TEXT))
                    .ifPresent(text -> turns.add(new ConversationTurn(speaker, text, instant(at),
                            Boolean.TRUE.equals(stored.get(VOICE)))));
        }
        return turns;
    }

    @Override
    public void append(BusinessId business, ContactPseudonym contact, List<ConversationTurn> turns, int keepLast,
            Instant forgetBefore, Instant expireAt) {
        DocumentReference doc = document(business, contact);
        List<Map<String, Object>> added = new ArrayList<>();
        for (ConversationTurn turn : turns) {
            // «voz» solo se escribe en los turnos que vienen de una nota de voz: los demás quedan como siempre.
            added.add(turn.voice()
                    ? Map.of(SPEAKER, turn.speaker() == Speaker.CLIENTE ? "cliente" : "asistente",
                            TEXT, cipher.encrypt(turn.text()), AT, timestamp(turn.at()), VOICE, true)
                    : Map.of(SPEAKER, turn.speaker() == Speaker.CLIENTE ? "cliente" : "asistente",
                            TEXT, cipher.encrypt(turn.text()), AT, timestamp(turn.at())));
        }
        FirestoreUsageRepository.await(firestore.runTransaction(transaction -> {
            List<Map<String, Object>> all = new ArrayList<>(storedTurns(transaction.get(doc).get()));
            all.addAll(added);
            // Un turno sin hora no se puede fechar: tampoco se conserva.
            all.removeIf(stored -> !(stored.get(AT) instanceof Timestamp at) || instant(at).isBefore(forgetBefore));
            List<Map<String, Object>> kept = all.subList(Math.max(0, all.size() - keepLast), all.size());
            transaction.set(doc, Map.of(TURNS, List.copyOf(kept), "expireAt", timestamp(expireAt)));
            return null;
        }, TRANSACTION_OPTIONS));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> storedTurns(DocumentSnapshot snapshot) {
        Object turns = snapshot.exists() ? snapshot.get(TURNS) : null;
        return turns instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    private DocumentReference document(BusinessId business, ContactPseudonym contact) {
        return firestore.collection(CONVERSATIONS).document(business.value() + "_" + contact.value());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), 0);
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
