package com.pablocoviza.assistant.driven.memory;

import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Sales en memoria: se pierden al reiniciar y con ellas la continuidad de los seudónimos. */
public class InMemoryContactSaltRepository implements ContactSaltRepository {

    private final Map<String, byte[]> salts = new ConcurrentHashMap<>();

    @Override
    public byte[] saltFor(String lookupId, byte[] newSalt) {
        return salts.computeIfAbsent(lookupId, id -> newSalt.clone()).clone();
    }
}
