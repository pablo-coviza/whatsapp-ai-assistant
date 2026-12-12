package com.pablocoviza.assistant.application.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.driven.memory.InMemoryContactSaltRepository;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** Las claves de seudónimo, y la derivada de los negocios virtuales de la demo por contacto (docs/demo-por-contacto.md). */
class PrivacyKeysTest {

    private static final BusinessId BASE = new BusinessId("barberia-norte");
    private static final BusinessId OTHER = new BusinessId("estudio-nora");
    private static final ContactId CONTACT = new ContactId("34600000001");

    private final PrivacyKeys keys = TestPrivacyKeys.keysWithDemo(BASE, BASE, OTHER);

    @Test
    void unNegocioConfiguradoUsaSuClave() {
        assertThat(keys.businessKey(OTHER)).isEqualTo(TestPrivacyKeys.key(OTHER.value().hashCode()));
        assertThat(keys.businessKey(BASE)).isEqualTo(TestPrivacyKeys.key(BASE.value().hashCode()));
    }

    @Test
    void laClaveDeUnaDemoEsElHmacDeLaClaveDeLaBaseConSuId() throws Exception {
        BusinessId lola = new BusinessId("demo-peluqueria-lola");

        byte[] key = keys.businessKey(lola);

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(keys.businessKey(BASE), "HmacSHA256"));
        assertThat(key).isEqualTo(mac.doFinal("demo-peluqueria-lola".getBytes(StandardCharsets.UTF_8)));
        assertThat(key).hasSize(32).isNotEqualTo(keys.businessKey(BASE));
    }

    @Test
    void laClaveDerivadaEsDistintaPorIdYEstable() {
        BusinessId lola = new BusinessId("demo-peluqueria-lola");
        BusinessId sur = new BusinessId("demo-barberia-sur");

        assertThat(keys.businessKey(lola)).isNotEqualTo(keys.businessKey(sur)).isEqualTo(keys.businessKey(lola));
        // Otra instancia con la misma clave de la base da la misma: no hay nada que guardar.
        assertThat(TestPrivacyKeys.keysWithDemo(BASE, BASE).businessKey(lola)).isEqualTo(keys.businessKey(lola));
        // Y depende de la clave de la base: con otra, cambia (destruir la base destruye las de sus demos).
        PrivacyKeys otherBaseKey = new PrivacyKeys(TestPrivacyKeys.key(1), TestPrivacyKeys.key(2), 1,
                Map.of(BASE, TestPrivacyKeys.key(99)), BASE);
        assertThat(otherBaseKey.businessKey(lola)).isNotEqualTo(keys.businessKey(lola));
    }

    @Test
    void sinNegocioBaseUnDemoNoTieneClave() {
        PrivacyKeys withoutDemo = TestPrivacyKeys.keys(BASE, OTHER);

        assertThatThrownBy(() -> withoutDemo.businessKey(new BusinessId("demo-peluqueria-lola")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("demo-peluqueria-lola");
    }

    @Test
    void conBaseSoloDeriveLosQueEmpiezanPorDemo() {
        assertThatThrownBy(() -> keys.businessKey(new BusinessId("peluqueria-lola")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("peluqueria-lola");
        assertThatThrownBy(() -> keys.businessKey(new BusinessId("demasiado-lejos")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unNegocioBaseSinClaveNoSeAcepta() {
        assertThatThrownBy(() -> TestPrivacyKeys.keysWithDemo(new BusinessId("sin-clave"), OTHER))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sin-clave");
    }

    @Test
    void elSeudonimoDelContactoEnUnaDemoEsEstableYDistintoDelDeLaBaseYDeOtraDemo() {
        Pseudonymizer pseudonymizer = new Pseudonymizer(keys, new InMemoryContactSaltRepository());
        BusinessId lola = new BusinessId("demo-peluqueria-lola");

        ContactPseudonym inLola = pseudonymizer.pseudonymOf(lola, CONTACT);

        assertThat(pseudonymizer.pseudonymOf(lola, CONTACT)).isEqualTo(inLola);
        assertThat(pseudonymizer.pseudonymOf(BASE, CONTACT)).isNotEqualTo(inLola);
        assertThat(pseudonymizer.pseudonymOf(new BusinessId("demo-barberia-sur"), CONTACT)).isNotEqualTo(inLola);
        assertThat(pseudonymizer.pseudonymOf(lola, new ContactId("34600000002"))).isNotEqualTo(inLola);
    }
}
