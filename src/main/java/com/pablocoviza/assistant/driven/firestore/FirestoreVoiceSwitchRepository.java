package com.pablocoviza.assistant.driven.firestore;

import static com.pablocoviza.assistant.driven.firestore.FirestoreUsageRepository.await;

import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.domain.model.BusinessId;
import java.util.Optional;

/**
 * Un documento por negocio en «voice_switches», con «voz_entrante» a true o false. Lo escribe
 * infra/scripts/voz-entrante.sh; la aplicación solo lo lee. Sin documento, vacío. Con documento y otra cosa en el
 * campo (o sin él), apagado: con la voz para todos, un documento a medias no puede encenderla.
 */
public class FirestoreVoiceSwitchRepository implements VoiceSwitchRepository {

    static final String VOICE_SWITCHES = "voice_switches";
    static final String ENABLED = "voz_entrante";

    private final Firestore firestore;

    public FirestoreVoiceSwitchRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    @Override
    public Optional<Boolean> voiceEnabled(BusinessId business) {
        DocumentSnapshot snapshot = await(firestore.collection(VOICE_SWITCHES).document(business.value()).get());
        return snapshot.exists() ? Optional.of(Boolean.TRUE.equals(snapshot.get(ENABLED))) : Optional.empty();
    }
}
