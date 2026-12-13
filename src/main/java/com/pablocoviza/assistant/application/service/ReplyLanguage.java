package com.pablocoviza.assistant.application.service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * El idioma en que se le contesta a un cliente de WhatsApp: español, como siempre, o inglés (12/12/2026). Decide los
 * textos fijos y la norma de idioma que recibe la IA. Es una regla sobre las palabras del mensaje, sin IA y sin
 * guardar ni registrar el texto: cuenta las palabras corrientes de cada idioma y gana el que tenga más. Con empate o
 * sin ninguna («ok», «5», un emoji, un audio que no se pudo escuchar) no dice nada, y quien llama mira lo que el
 * cliente escribió antes; si tampoco hay, español.
 *
 * <p>Las listas son de palabras que solo son de un lado. No están las que se escriben igual en inglés y en castellano
 * o valenciano («no», «me», «a», «i», «he», «has», «son», «on», «in», «any», «cost», «be», «just», «am») ni las que
 * se dicen aquí aunque sean inglesas («ok», «sorry», «bye», «hey», «cash», «booking»). «Hi» y «can» sí cuentan como
 * inglés: en «hi ha» lo empata el «ha», y con empate manda lo de antes.
 */
public enum ReplyLanguage {
    ES,
    EN,
    /**
     * Valenciano. detect() nunca lo devuelve: solo lo pone quien atiende la nota de voz de un cliente que ya escribía
     * en valenciano, para que la IA le conteste en valenciano aunque la nota se haya transcrito en castellano.
     */
    VA;

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NOT_LETTERS = Pattern.compile("[^a-z]+");

    private static final Set<String> ENGLISH = words("the and is are was were been you your yours my we our they their"
            + " she it its this that these those what when where which who why how much many do does did doing have"
            + " having would could should will want need like please pls thanks thank thx hello hi yes yeah not of to"
            + " for with from about at an if but there here some get got know book appointment appointments price"
            + " prices open opening close closed hours today tomorrow tonight morning afternoon evening week speak"
            + " talk person human someone anyone help good address available haircut beard pay card by more long take"
            + " too also now ask tell send see can im dont cant whats");

    private static final Set<String> SPANISH = words("el la los las un una unos unas de del al que y e en es por para"
            + " con sin se lo le les mi tu su te como cuando donde cuanto cuanta cual quien hola buenas buenos dias"
            + " tardes noches gracias quiero queria puedo puede puedes tengo tiene tienes teneis hay pero si mas muy"
            + " esta este esto eso esa ese hoy manana cita precio hora horario ha han soy eres somos sois ser estar"
            + " estoy vale cuesta favor porque tambien ya nos os els amb per vull tinc quant costa dema bon dia"
            + " gracies puc teniu molt tot quin quina hui avui pel als dels hem heu havia");

    /**
     * Palabras que solo son del valenciano: ni castellanas ni inglesas (no están «tall», «per», «on», «com» ni «hi»).
     * Sirven para saber con qué idiomas se escucha la nota de voz de un cliente (docs/voz/03-diseno.md, 3.6).
     */
    private static final Set<String> VALENCIAN = words("vull voldria tinc puc estic teniu esteu obriu tanqueu podeu"
            + " voleu feu quant quanta quina quin quan amb molt molta moltes gracies bon bona vesprada nit mati dema"
            + " hui avui dilluns dimarts dimecres dijous divendres dissabte diumenge preu cabells aixo aquest aquesta"
            + " tambe nomes adeu nosaltres vosaltres necessite necessito voldriem dels als pel");

    /** Si el texto está en valenciano: lleva alguna palabra que solo es suya. */
    public static boolean valencian(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (String word : NOT_LETTERS.split(fold(text))) {
            if (VALENCIAN.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /** El idioma del texto, o vacío si sus palabras no lo dicen. */
    public static Optional<ReplyLanguage> detect(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String folded = fold(text);
        int english = 0;
        int spanish = 0;
        for (String word : NOT_LETTERS.split(folded)) {
            if (ENGLISH.contains(word)) {
                english++;
            } else if (SPANISH.contains(word)) {
                spanish++;
            }
        }
        if (english == spanish) {
            return Optional.empty();
        }
        return Optional.of(english > spanish ? EN : ES);
    }

    private static Set<String> words(String list) {
        return Set.copyOf(List.of(list.split(" ")));
    }
}
