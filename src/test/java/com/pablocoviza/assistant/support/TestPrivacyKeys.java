package com.pablocoviza.assistant.support;

import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.settings.PrivacyKeys;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.driven.memory.InMemoryContactSaltRepository;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Claves fijas de prueba, distintas entre sí. Nunca se usan fuera de los tests. */
public final class TestPrivacyKeys {

    private TestPrivacyKeys() {
    }

    public static byte[] key(int seed) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) seed);
        return key;
    }

    public static PrivacyKeys keys(BusinessId... businesses) {
        Map<BusinessId, byte[]> businessKeys = Stream.of(businesses)
                .collect(Collectors.toMap(Function.identity(), b -> key(b.value().hashCode())));
        return new PrivacyKeys(key(1), key(2), 1, businessKeys);
    }

    public static Pseudonymizer pseudonymizer(BusinessId... businesses) {
        return new Pseudonymizer(keys(businesses), new InMemoryContactSaltRepository());
    }

    /** Con negocio base de la demo por contacto: los «demo-…» tienen la clave derivada de la suya. */
    public static PrivacyKeys keysWithDemo(BusinessId demoBase, BusinessId... businesses) {
        PrivacyKeys plain = keys(businesses);
        return new PrivacyKeys(plain.lookupKey(), plain.messageKey(), plain.messageKeyVersion(), plain.businessKeys(), demoBase);
    }

    public static Pseudonymizer pseudonymizerWithDemo(BusinessId demoBase, BusinessId... businesses) {
        return new Pseudonymizer(keysWithDemo(demoBase, businesses), new InMemoryContactSaltRepository());
    }
}
