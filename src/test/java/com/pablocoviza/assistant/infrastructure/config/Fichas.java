package com.pablocoviza.assistant.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.service.booking.CalendarText;
import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import com.pablocoviza.assistant.domain.agenda.BookableService;
import java.io.IOException;
import java.util.List;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.Resource;

/** Las fichas de negocio de config/, como las carga la app, y lo que toda ficha con agenda debe cumplir. */
final class Fichas {

    private Fichas() {
    }

    static List<AssistantProperties.BusinessConfig> businesses(Resource yaml) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("ficha", yaml);
        return new Binder(ConfigurationPropertySources.from(sources))
                .bind("assistant.businesses", Bindable.listOf(AssistantProperties.BusinessConfig.class)).get();
    }

    /**
     * Lo que dice la IA y lo que enseñan los menús salen de dos sitios de la ficha: deben cuadrar (I1). Y el
     * prompt no deja que la IA pregunte «¿quieres reservar?», porque un «sí» suelto no reserva nada.
     */
    static void assertPromptMatchesMenus(AssistantProperties.BusinessConfig business, AgendaSettings agenda) {
        for (BookableService service : agenda.services()) {
            assertThat(business.instructions()).contains("- " + service.name() + ": "
                    + CalendarText.duration(service.duration()) + ", " + CalendarText.price(service.priceEur()) + "\n");
        }
        assertThat(business.instructions().lines().filter(line -> line.startsWith("- "))).hasSize(agenda.services().size());
        assertThat(business.instructions()).contains(agenda.address()).contains("no le preguntes si quiere reservar");
    }
}
