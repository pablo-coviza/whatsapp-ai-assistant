package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.domain.model.OutgoingMessage.Button;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Buttons;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.ListMenu;
import com.pablocoviza.assistant.domain.model.OutgoingMessage.Row;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Los límites de Meta de los mensajes interactivos (documentación leída el 21/10/2026), justo en el borde. */
class OutgoingMessageTest {

    @Test
    void botonesEnElLimiteSiYUnoMasNo() {
        assertThatCode(() -> new Buttons("x".repeat(1024), List.of(
                new Button("a".repeat(256), "t".repeat(20)), new Button("b", "Otro"), new Button("c", "Tercero"))))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> new Buttons("x".repeat(1025), List.of(new Button("a", "A")))).hasMessageContaining("1.024");
        assertThatThrownBy(() -> new Button("a".repeat(257), "A")).hasMessageContaining("256");
        assertThatThrownBy(() -> new Button("a", "t".repeat(21))).hasMessageContaining("20");
        assertThatThrownBy(() -> new Buttons("x", List.of(new Button("a", "A"), new Button("b", "B"), new Button("c", "C"),
                new Button("d", "D")))).hasMessageContaining("de 1 a 3");
        assertThatThrownBy(() -> new Buttons("x", List.of())).hasMessageContaining("de 1 a 3");
        assertThatThrownBy(() -> new Buttons("x", List.of(new Button("a", "A"), new Button("a", "B")))).hasMessageContaining("ids");
        assertThatThrownBy(() -> new Buttons("x", List.of(new Button("a", "A"), new Button("b", "A")))).hasMessageContaining("títulos");
    }

    @Test
    void listaEnElLimiteSiYUnoMasNo() {
        List<Row> ten = IntStream.range(0, 10).mapToObj(i -> new Row(i + "r".repeat(199), "t".repeat(24), "d".repeat(72))).toList();
        assertThatCode(() -> new ListMenu("x".repeat(4096), "b".repeat(20), "s".repeat(24), ten)).doesNotThrowAnyException();

        List<Row> eleven = IntStream.range(0, 11).mapToObj(i -> new Row("r" + i, "Fila", null)).toList();
        assertThatThrownBy(() -> new ListMenu("x", "Ver", "Sección", eleven)).hasMessageContaining("de 1 a 10");
        assertThatThrownBy(() -> new ListMenu("x".repeat(4097), "Ver", "Sección", ten)).hasMessageContaining("4.096");
        assertThatThrownBy(() -> new ListMenu("x", "b".repeat(21), "Sección", ten)).hasMessageContaining("botón");
        assertThatThrownBy(() -> new ListMenu("x", "Ver", "s".repeat(25), ten)).hasMessageContaining("sección");
        assertThatThrownBy(() -> new Row("r".repeat(201), "Fila", null)).hasMessageContaining("200");
        assertThatThrownBy(() -> new Row("r", "t".repeat(25), null)).hasMessageContaining("24");
        assertThatThrownBy(() -> new Row("r", "Fila", "d".repeat(73))).hasMessageContaining("72");
    }
}
