package com.pablocoviza.assistant.application.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cifra el texto que se guarda (la memoria de 24 h) con AES-256-GCM y una clave derivada de la de mensajes
 * (HKDF-SHA256 con la etiqueta «conversacion»): no hace falta otra clave en los secretos y la de mensajes nunca se
 * usa tal cual para cifrar. Cada texto lleva la versión de la clave delante («v1:»): si la clave cambia, lo
 * guardado con la anterior se ignora y caduca solo.
 */
public final class TextCipher {

    static final String LABEL = "conversacion";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final String prefix;
    private final SecureRandom random = new SecureRandom();

    public TextCipher(byte[] masterKey, int keyVersion) {
        this(masterKey, keyVersion, LABEL);
    }

    /** label: para qué se cifra («conversacion», «agenda»): cada etiqueta deriva su propia clave. */
    public TextCipher(byte[] masterKey, int keyVersion, String label) {
        this.key = new SecretKeySpec(hkdf(masterKey, label), "AES");
        this.prefix = "v" + keyVersion + ":";
    }

    public String encrypt(String plain) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = Arrays.copyOf(iv, iv.length + sealed.length);
            System.arraycopy(sealed, 0, out, iv.length, sealed.length);
            return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se puede cifrar", e);
        }
    }

    /** Vacío si es de otra versión de clave, está alterado o no se puede leer: nunca lanza. */
    public Optional<String> decrypt(String stored) {
        if (stored == null || !stored.startsWith(prefix)) {
            return Optional.empty();
        }
        try {
            byte[] in = Base64.getUrlDecoder().decode(stored.substring(prefix.length()));
            if (in.length <= IV_BYTES) {
                return Optional.empty();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            return Optional.of(new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** HKDF-SHA256 (RFC 5869) con sal vacía: una clave de 32 bytes para esa etiqueta. */
    static byte[] hkdf(byte[] ikm, String info) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(info.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 1);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se puede derivar la clave", e);
        }
    }
}
