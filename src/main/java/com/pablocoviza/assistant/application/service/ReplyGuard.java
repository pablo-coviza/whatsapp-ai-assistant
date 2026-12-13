package com.pablocoviza.assistant.application.service;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * El validador determinista de cada respuesta de la IA antes de enviarla (invariantes I1, I2 e I11 del plan): los
 * importes tienen que estar en la ficha, en cifras («45 €», «45,00 €», «€45») o en letra («cuarenta y cinco euros»); los
 * enlaces, en un sitio de la ficha; y no se da ningún teléfono que no esté en ella. No lee el texto del cliente ni
 * guarda nada: compara la respuesta con lo que el negocio aprobó. Si bloquea, quien llama regenera una vez y, si
 * vuelve a bloquear, manda la respuesta prudente y traspasa.
 */
public final class ReplyGuard {

    /** La regla que ha fallado, como va en el evento atencion. */
    public enum Rule {
        IMPORTE("daba un importe que no está en la ficha"),
        ENLACE("daba un enlace que no está en la ficha"),
        TELEFONO("daba un número de teléfono");

        private final String hint;

        Rule(String hint) {
            this.hint = hint;
        }

        public String hint() {
            return hint;
        }
    }

    /** Lo que la ficha permite. Se calcula una vez por negocio. */
    public record Allowed(Set<String> amounts, Set<String> sites, Set<String> phones) {

        public static final Allowed NOTHING = new Allowed(Set.of(), Set.of(), Set.of());

        public Allowed {
            amounts = Set.copyOf(amounts);
            sites = Set.copyOf(sites);
            phones = Set.copyOf(phones);
        }
    }

    private static final Pattern AMOUNT_DIGITS = Pattern.compile(
            "(?<![\\d,.])(\\d{1,3}(?:[. ]\\d{3})+|\\d+)(?:([,.])(\\d{1,2}))?(?!\\d)\\s?(?:€|euros?\\b|eur\\b)",
            Pattern.CASE_INSENSITIVE);
    /**
     * El importe con el símbolo delante y pegado, como se escribe en inglés («€15», «€1,200.50»): sin esto, una
     * respuesta en inglés se saltaría la comprobación de importes (12/12/2026). El «€» no puede ser el de un importe
     * anterior («15 €30» no existe, pero «15 € 30 min» sí: por eso van pegados y sin cifra delante).
     */
    private static final Pattern AMOUNT_PREFIXED = Pattern.compile(
            "(?<!\\d)(?<!\\d\\s)€(\\d{1,3}(?:[.,]\\d{3})+|\\d+)(?:([,.])(\\d{1,2}))?(?!\\d)");
    private static final Pattern AMOUNT_WORDS = Pattern.compile(
            "\\b((?:[a-záéíóú]+\\s){1,7}?)euros?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:https?://|www\\.)[^\\s<>()\"'«»]+");
    private static final Pattern LINK_TAIL = Pattern.compile("[.,;:!?]+$");
    /**
     * Un dominio suelto en la ficha («pablocoviza.com», «reservas.nora.es/cita», el de un correo): su sitio cuenta como
     * permitido, con los terminales que usan los negocios; así la IA puede escribirlo con https:// delante sin que el
     * validador la haga regenerar. En las respuestas solo se miran los enlaces de verdad (LINK): un dominio suelto no
     * es un enlace que el cliente pueda tocar.
     */
    private static final Pattern BARE_DOMAIN = Pattern.compile(
            "(?i)(?<![\\w.-])((?:[a-z0-9-]+\\.)+(?:com|es|net|org|eu|app|io|cat|info|me|shop|online|site|store|tech"
                    + "|digital|cloud|dev|co|biz))(?![\\w-])");
    private static final Pattern WWW = Pattern.compile("^www\\.");
    private static final Pattern PHONE = Pattern.compile("(?<![\\d€])\\+?\\d[\\d .]{7,16}\\d(?![\\d€]|\\s?(?:€|euros?\\b))");
    private static final Pattern NOT_DIGITS = Pattern.compile("\\D");

    private ReplyGuard() {
    }

    /** Lo que permite una ficha: sus importes, sus sitios web y sus teléfonos. prices: los de la agenda, si hay. */
    public static Allowed allowedFrom(String instructions, List<BigDecimal> prices) {
        Set<String> amounts = new HashSet<>(amounts(instructions));
        for (BigDecimal price : prices) {
            amounts.add(normalize(price));
        }
        Set<String> sites = new HashSet<>();
        for (String link : links(instructions)) {
            sites.add(site(link));
        }
        Matcher domains = BARE_DOMAIN.matcher(instructions);
        while (domains.find()) {
            sites.add(host(domains.group(1)));
        }
        return new Allowed(amounts, sites, phones(instructions));
    }

    /** La primera regla que la respuesta rompe, por orden de gravedad: teléfono, importe, enlace. */
    public static Optional<Rule> check(String reply, Allowed allowed) {
        for (String phone : phones(reply)) {
            if (!allowed.phones().contains(phone)) {
                return Optional.of(Rule.TELEFONO);
            }
        }
        for (String amount : amounts(reply)) {
            if (!allowed.amounts().contains(amount)) {
                return Optional.of(Rule.IMPORTE);
            }
        }
        for (String link : links(reply)) {
            if (!allowed.sites().contains(site(link))) {
                return Optional.of(Rule.ENLACE);
            }
        }
        return Optional.empty();
    }

    /** La IA ha contestado que no lo sabe: el código manda la respuesta prudente en su lugar. */
    public static boolean unsure(String reply) {
        return reply != null && reply.contains(ConversationPrompt.UNSURE);
    }

    /** Los importes de un texto, normalizados («45,00» y «cuarenta y cinco» son «45»). */
    static Set<String> amounts(String text) {
        Set<String> found = new HashSet<>();
        Matcher digits = AMOUNT_DIGITS.matcher(text);
        while (digits.find()) {
            String whole = digits.group(1).replaceAll("[. ]", "");
            String fraction = digits.group(3) == null ? "" : "." + digits.group(3);
            found.add(normalize(new BigDecimal(whole + fraction)));
        }
        Matcher prefixed = AMOUNT_PREFIXED.matcher(text);
        while (prefixed.find()) {
            String whole = prefixed.group(1).replaceAll("[.,]", "");
            String fraction = prefixed.group(3) == null ? "" : "." + prefixed.group(3);
            found.add(normalize(new BigDecimal(whole + fraction)));
        }
        Matcher words = AMOUNT_WORDS.matcher(text);
        while (words.find()) {
            SpanishNumbers.parse(words.group(1)).ifPresent(n -> found.add(normalize(BigDecimal.valueOf(n))));
        }
        return found;
    }

    static Set<String> links(String text) {
        Set<String> found = new HashSet<>();
        Matcher matcher = LINK.matcher(text);
        while (matcher.find()) {
            found.add(LINK_TAIL.matcher(matcher.group()).replaceAll("").toLowerCase(Locale.ROOT));
        }
        return found;
    }

    /** Los teléfonos de un texto: 9 cifras o más seguidas, con espacios o puntos, sin el prefijo del país. */
    static Set<String> phones(String text) {
        Set<String> found = new HashSet<>();
        Matcher matcher = PHONE.matcher(text);
        while (matcher.find()) {
            String digits = NOT_DIGITS.matcher(matcher.group()).replaceAll("");
            if (digits.length() >= 9) {
                found.add(digits.substring(digits.length() - 9));
            }
        }
        return found;
    }

    /**
     * El sitio de un enlace: su host, sin esquema, sin «www.» y sin la ruta. «www.nora.example/x», «https://nora.example»
     * y «http://www.nora.example» son el mismo sitio; «nora.example.evil.test» no lo es.
     */
    static String site(String link) {
        String rest = link.replaceFirst("(?i)^https?://", "");
        return host(rest.split("[/?#]", 2)[0]);
    }

    private static String host(String host) {
        return WWW.matcher(host.toLowerCase(Locale.ROOT)).replaceFirst("");
    }

    private static String normalize(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    /** Números en letra, de cero a nueve mil novecientos noventa y nueve: lo que cabe en un precio. */
    static final class SpanishNumbers {

        private static final Map<String, Integer> UNITS = Map.ofEntries(
                Map.entry("cero", 0), Map.entry("un", 1), Map.entry("uno", 1), Map.entry("una", 1), Map.entry("dos", 2),
                Map.entry("tres", 3), Map.entry("cuatro", 4), Map.entry("cinco", 5), Map.entry("seis", 6),
                Map.entry("siete", 7), Map.entry("ocho", 8), Map.entry("nueve", 9), Map.entry("diez", 10),
                Map.entry("once", 11), Map.entry("doce", 12), Map.entry("trece", 13), Map.entry("catorce", 14),
                Map.entry("quince", 15), Map.entry("dieciseis", 16), Map.entry("diecisiete", 17),
                Map.entry("dieciocho", 18), Map.entry("diecinueve", 19), Map.entry("veinte", 20),
                Map.entry("veintiun", 21), Map.entry("veintiuno", 21), Map.entry("veintidos", 22),
                Map.entry("veintitres", 23), Map.entry("veinticuatro", 24), Map.entry("veinticinco", 25),
                Map.entry("veintiseis", 26), Map.entry("veintisiete", 27), Map.entry("veintiocho", 28),
                Map.entry("veintinueve", 29));
        private static final Map<String, Integer> TENS = Map.of(
                "treinta", 30, "cuarenta", 40, "cincuenta", 50, "sesenta", 60, "setenta", 70, "ochenta", 80,
                "noventa", 90);
        private static final Map<String, Integer> HUNDREDS = Map.ofEntries(
                Map.entry("cien", 100), Map.entry("ciento", 100), Map.entry("doscientos", 200),
                Map.entry("doscientas", 200), Map.entry("trescientos", 300), Map.entry("trescientas", 300),
                Map.entry("cuatrocientos", 400), Map.entry("cuatrocientas", 400), Map.entry("quinientos", 500),
                Map.entry("quinientas", 500), Map.entry("seiscientos", 600), Map.entry("seiscientas", 600),
                Map.entry("setecientos", 700), Map.entry("setecientas", 700), Map.entry("ochocientos", 800),
                Map.entry("ochocientas", 800), Map.entry("novecientos", 900), Map.entry("novecientas", 900));

        private SpanishNumbers() {
        }

        /** El número que dicen esas palabras; vacío si no son un número entero. Se ignora lo que va delante. */
        static Optional<Integer> parse(String words) {
            String plain = Normalizer.normalize(words, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                    .toLowerCase(Locale.ROOT).strip();
            List<String> tokens = List.of(plain.split("\\s+"));
            // Se prueba desde cada palabra hacia el final: «cuesta cuarenta y cinco» → «cuarenta y cinco».
            for (int start = 0; start < tokens.size(); start++) {
                Optional<Integer> value = parseAll(tokens.subList(start, tokens.size()));
                if (value.isPresent()) {
                    return value;
                }
            }
            return Optional.empty();
        }

        private static Optional<Integer> parseAll(List<String> tokens) {
            int total = 0;
            int current = 0;
            int i = 0;
            boolean any = false;
            while (i < tokens.size()) {
                String token = tokens.get(i);
                if (token.equals("mil")) {
                    total += (current == 0 ? 1 : current) * 1000;
                    current = 0;
                } else if (HUNDREDS.containsKey(token)) {
                    current += HUNDREDS.get(token);
                } else if (TENS.containsKey(token)) {
                    current += TENS.get(token);
                    if (i + 2 < tokens.size() && tokens.get(i + 1).equals("y") && UNITS.containsKey(tokens.get(i + 2))
                            && UNITS.get(tokens.get(i + 2)) < 10) {
                        current += UNITS.get(tokens.get(i + 2));
                        i += 2;
                    }
                } else if (UNITS.containsKey(token)) {
                    current += UNITS.get(token);
                } else {
                    return Optional.empty();
                }
                any = true;
                i++;
            }
            return any ? Optional.of(total + current) : Optional.empty();
        }
    }
}
