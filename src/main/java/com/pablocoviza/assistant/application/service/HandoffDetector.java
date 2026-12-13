package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.domain.model.HandoffReason;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Cuándo un mensaje pasa al negocio sin que lo vea la IA (plan C4: «pide persona y queja: traspaso en el primer
 * turno»; «salud: traspaso sin consejo»). Son reglas, no la IA: se deciden antes de llamar a ningún modelo y con el
 * texto normalizado (sin acentos, en minúsculas y solo letras). Si varias encajan, manda la más delicada: salud,
 * luego queja, luego insulto y por último pedir una persona. Pedir perdón por molestar («perdona la molestia») no es
 * salud si todo lo demás del mensaje es una consulta corriente. Las reglas de salud son frases concretas y no lo
 * cubren todo: antes de añadir una, se pone en la tabla de HandoffDetectorTest junto a las consultas corrientes que
 * se le parecen («¿duele la cera?», «alcohol en sangre»), que tienen que seguir llegando al asistente. Las mismas cuatro
 * reglas en inglés están en HandoffRulesEn (12/12/2026) y se miran con todos los mensajes, detrás de las de aquí.
 */
public final class HandoffDetector {

    private static final Pattern NOT_LETTERS = Pattern.compile("[^a-z\\s]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    /** Un corte entre frases: todo lo que no sea letra, cifra o espacio (signos, guiones, saltos de línea, emojis). */
    private static final Pattern BREAKS = Pattern.compile("[^a-z0-9 ]+");
    /**
     * Lo que no es letra latina, cifra, espacio, signo de puntuación, «€» ni un emoji de cortesía (con su tono de
     * piel): un emoji de embarazada o de fiebre, «39º» u otro alfabeto también pueden hablar de salud.
     */
    private static final Pattern UNKNOWN_SYMBOL = Pattern.compile("[^a-z0-9\\s\\h\\p{P}€"
            + "\\x{1F64F}\\x{1F642}\\x{1F60A}\\x{1F44B}\\x{1F3FB}-\\x{1F3FF}]");
    private static final Pattern REPEATED_BREAKS = Pattern.compile("\\|[\\s|]*");
    private static final Pattern NOT_LETTERS_OR_DIGITS = Pattern.compile("[^a-z0-9]+");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    /**
     * La palabra que anuncia el aviso de IA, sola o con puntuación: «escribe PERSONA» en castellano y «type PERSON» en
     * inglés (EnglishTexts). Valen las dos, se escriba en el idioma que se escriba, y también «human».
     */
    private static final Set<String> PERSONA_WORDS = Set.of("persona", "person", "human");

    private static final String SOMEONE = "(alguien|una persona|un humano|una humana|un ser humano|un agente|un operador"
            + "|una operadora|un empleado|una empleada|el dueno|la duena|el encargado|la encargada|el jefe|la jefa"
            + "|el responsable|la responsable|el gerente|la gerente|un profesional|el peluquero|la peluquera|el barbero"
            + "|la barbera|el estilista|la estilista|una persona real|una persona de verdad|alguien de verdad"
            + "|alguien real|el propietario|la propietaria)";
    private static final String BOT = "(bot|robot|maquina|un bot|un robot|una maquina|la ia|una ia|un ordenador"
            + "|un contestador|un automatico)";

    private static final List<Pattern> PERSON = List.of(
            words("(hablar|charlar|tratar|comunicarme|contactar|ponerme en contacto) con " + SOMEONE),
            words("(pasame|pasadme|pasarme|ponme|ponedme|ponerme|conectame|conectadme|conectarme|contactame|contactadme"
                    + "|derivame|derivadme|me pasas|me pones|me podeis pasar|me puedes pasar|me podeis poner|me puedes poner)"
                    + " con " + SOMEONE),
            words("(quiero|necesito|prefiero|me gustaria|puede ser|podria ser|exijo|pido) (que me (atienda|conteste"
                    + "|responda|llame|escriba|lo lleve)|hablar con|a) " + SOMEONE),
            words("(me (puede|podria|podeis|podria|podrias)|puede|podria|podeis) (atender|contestar|responder|llamar"
                    + "|escribir) " + SOMEONE),
            words("que me (atienda|conteste|responda|llame|escriba) " + SOMEONE),
            words("(atiendeme|contestame|respondeme|llamame|llamadme|escribeme|escribidme) (tu|alguien|una persona"
                    + "|un humano|el dueno|la duena)"),
            words("(hay|esta|queda) (alguien|alguna persona|algun humano) (ahi|por ahi|detras|al otro lado|real|de verdad)"),
            words("no (quiero|me apetece|pienso|voy a) (hablar|tratar|seguir|discutir)( esto)? con " + BOT),
            words("no quiero " + BOT),
            words("(quiero|necesito|prefiero|exijo) (atencion|un trato|una atencion) (humana|personal|de una persona)"),
            words("(me (llamas|llamais|podeis llamar|puedes llamar|podrias llamar)|podeis llamarme|puedes llamarme"
                    + "|llamadme|llamame|que me (llame|llamen) " + SOMEONE + ")"),
            words("(un|el) humano por favor"),
            words("(no eres|eres) " + BOT + "( verdad)? (quiero|prefiero|necesito) " + SOMEONE));

    // El texto normalizado no lleva cifras ni dos espacios seguidos: «llevo 20 minutos» llega como «llevo minutos», y
    // una regla que acabe en espacio o espere «\\d+» (una o más cifras) no casa nunca (1/12/2026).
    private static final String ABOUT = "(mas de |casi |como |unos |unas )?";
    private static final String SOME_TIME = "([a-z]+ )?(minutos|horas)";
    private static final String WAITED = "(llevo|llevamos|estuve|estuvimos|he estado|hemos estado)";

    private static final List<Pattern> COMPLAINT = List.of(
            words("(una|mi|la|poner|presentar|tengo|tener|hacer|quiero poner|voy a poner) (queja|reclamacion)"),
            words("(quejarme|reclamar|reclamo|reclamarlo|denunciar|denunciaros|denuncia|me quejo)"),
            words("hoja de reclamaciones"),
            words("(es|esto es|me parece|ha sido|fue|sois) (una|un) (estafa|verguenza|robo|timo|escandalo|abuso"
                    + "|desastre|chapuza|verguenza ajena|tomadura de pelo|falta de respeto)"),
            words("(me (habeis|han|has|ha)|nos (habeis|han)) (estafado|timado|robado|enganado|cobrado de mas"
                    + "|cobrado dos veces|dejado (plantado|plantada|tirado|tirada|colgado|colgada)|hecho (esperar|un destrozo"
                    + "|una chapuza|polvo)|destrozado|quemado|estropeado|fastidiado|arruinado)"),
            words("(me|nos) (dejasteis|dejaste|dejaron|dejo|habeis dejado|han dejado|has dejado|ha dejado) (plantado"
                    + "|plantada|plantados|plantadas|tirado|tirada|tirados|tiradas|colgado|colgada|colgados|colgadas)"),
            // Dicho al negocio («me estafasteis») vale solo. De otros («me engañaron en otra autoescuela») o cobrar,
            // solo con la coletilla, como antes.
            words("(me|nos) (estafasteis|estafaste|timasteis|timaste|robasteis(?! el corazon)|robaste(?! el corazon)"
                    + "|enganasteis|enganaste|quemasteis|quemaste)"),
            words("(me|nos) (cobrasteis|cobraste|cobraron|robaron|estafaron|timaron|enganaron) (de mas|dos veces|mal)"),
            words("(estoy|estamos|quedo|me quedo) (muy )?(descontento|descontenta|decepcionado|decepcionada|indignado"
                    + "|indignada|harto|harta|cabreado|cabreada|enfadado|enfadada|molesto|molesta)"),
            words("(no (pienso|voy a) volver|no vuelvo (mas|nunca)|nunca mas vuelvo|no volvere)"),
            words("(devolvedme|devuelveme|devolverme|devolucion de|quiero que me devolvais|exijo que me devolvais) (el|mi) dinero"),
            words("(pesimo|pesima|lamentable|inaceptable|vergonzoso|vergonzosa|nefasto|nefasta|horrible|horroroso"
                    + "|horrorosa|fatal) (servicio|trato|atencion|experiencia|corte|trabajo|resultado)"),
            words("(servicio|trato|atencion|experiencia|corte|trabajo|resultado) (pesimo|pesima|lamentable|inaceptable"
                    + "|vergonzoso|vergonzosa|nefasto|nefasta|horrible|horroroso|horrorosa|fatal|de pena|pesimo)"),
            words("(me|nos) (ha|han|habeis) (quedado|dejado) (fatal|horrible|destrozado|destrozada|hecho un desastre"
                    + "|hecho una chapuza|un desastre|una chapuza)"),
            words("(mal|muy mal|fatal|horrible) (hecho|cortado|teñido|tenido|atendido|atendida|tratado|tratada)"),
            words(WAITED + " " + ABOUT + "(una hora|dos horas|media hora|un cuarto de hora|tres cuartos de hora|"
                    + SOME_TIME + "|un monton|mucho rato|un buen rato|muchisimo)( y media| y pico| larga| largas)?"
                    + " (esperando|de espera)"),
            words("(esperando|de espera) (mas de )?(una hora|dos horas|media hora)"),
            // Con la cifra perdida, «esperando minutos» solo cuenta tras «llevo»: «¿cuánto hay de espera, 20 minutos?» no.
            words("(llevo|llevamos|estoy|estamos|sigo|seguimos|estuve|estuvimos|he estado|hemos estado) esperando"
                    + " (mas de |casi )?(minutos|horas)"),
            words("(sin avisar|sin avisarme|sin decirme nada) (me|nos) (habeis|han|ha)"),
            words("(queja|reclamacion|reclamaciones) (formal|oficial|por escrito)"),
            words("(?<! no )(voy a|pienso|quiero|tendre que) (poner|dejar|escribir|poneros|dejaros|ponerte|dejarte) una"
                    + " ((mala|pesima) (resena|valoracion|opinion|critica)"
                    + "|(resena|valoracion|opinion|critica) (mala|negativa|pesima))"),
            words("(hablare|hablar|ir|acudir|acudire|voy) (con|a) (consumo|la ocu|un abogado|mi abogado|la policia)"));

    private static final List<Pattern> INSULT = List.of(
            words("(gilipollas|imbecil|imbeciles|idiota|idiotas|subnormal|subnormales|estupido|estupida|estupidos"
                    + "|estupidas|inutil|inutiles|capullo|capullos|capulla|payaso|payasa|payasos|cabron|cabrona"
                    + "|cabrones|cabronas|maricon|mamon|mamones|gilipuertas|anormal|anormales|tarado|tarada|retrasado"
                    + "|retrasada|mongolo|mongola|sinverguenza|sinverguenzas|ladron|ladrona|ladrones|estafador"
                    + "|estafadores|estafadora|chapuzas|incompetente|incompetentes|basura|escoria|cretino|cretina"
                    + "|memo|mema|lerdo|lerda|tonto del culo|tonta del culo|tontos del culo|puto bot|puta mierda"
                    + "|mierda|puto asistente|puto robot|puta ia|puto chat|puta aplicacion)"),
            words("(hijo|hija|hijos|hijas) de (puta|perra)"),
            words("(que te den|que os den|vete a la mierda|iros a la mierda|idos a la mierda|jodete|jodeos|que te jodan"
                    + "|que os jodan|me cago en|dais asco|das asco|me dais asco|me das asco|sois (una|unos|unas) (basura"
                    + "|mierda|verguenza|inutiles|ineptos|ineptas|chapuzas|payasos|sinverguenzas|ladrones|estafadores)"
                    + "|eres (una|un) (basura|mierda|inutil|inepto|inepta|chapuza|payaso|payasa|sinverguenza|ladron"
                    + "|ladrona|estafador|estafadora)|de puta pena|una puta mierda)"));

    // Síntomas dichos con frases corrientes (1/12/2026): «me sigue doliendo», «me he quemado con el láser» o «estoy
    // de 5 meses» no llevan ninguna palabra de la lista y llegaban a la IA. Son frases concretas, en primera persona
    // o de alguien («le duele»), para no llevarse las preguntas de antes de venir («¿duele la cera?», «¿el láser
    // quema la piel?»). Una quemadura o una rojez cuentan si son del cuerpo: el pelo quemado es una queja y el
    // semáforo en rojo, una clase.
    private static final String BODY = "(?:piel|cara|zona|pierna|piernas|axila|axilas|ingle|ingles|labio|labios|espalda"
            + "|brazo|brazos|cuello|cuero cabelludo|cabeza|frente|nariz|ceja|cejas|ojo|ojos|parpado|parpados|mano|manos"
            + "|pie|pies|pecho|barriga|tripa|abdomen|muslo|muslos|rodilla|rodillas|oreja|orejas|nuca|mejilla|mejillas"
            + "|barbilla|menton|dedo|dedos|hombro|hombros|gluteo|gluteos|pubis|tobillo|tobillos|entrecejo)";
    private static final String THE = "(?:la|el|las|los|mi|mis|toda la|todo el)";
    private static final String NOT_HAIR = "(?! (?:un poco |un poquito |algo |mucho |bastante |todo |toda |todos |todas )?(?:el|la|los"
            + "|las|mi|mis|un|una|unos|unas) (?:pelo|cabello|flequillo|puntas|mechas|mechon|mechones|melena|barba|rizos"
            + "|tinte|color|raices|tupe) )";
    /** «No me dolió», «apenas me dolió» y «me dolió menos de lo que pensaba» son de quien da las gracias. */
    private static final String NOT_DENIED = "(?<! no )(?<! ni )(?<! apenas )(?<! nunca )(?<! tampoco )";
    private static final String NOT_LESS = "(?! (?:menos|nada|poco|poquisimo|muy poco) )";
    private static final String NOT_DENIED_VA = "(?<! no )(?<! ni )(?<! tampoc )(?<! mai )";
    private static final String HAS = "(?:tengo|tiene|tenia|sigo con|me ha quedado|me quedo|me habeis dejado"
            + "|me dejasteis|me han dejado|me dejaron|me dejo|me ha dejado|se me ha puesto|se me han puesto|se me puso"
            + "|se me pusieron|se me ha quedado|se me quedo|se me pone|se me ponen)";
    private static final String IS = "(?:esta|que este|estan|que esten|sigue|siguen|siga|sigan|continua|continuan|se ha puesto"
            + "|se han puesto|se me ha puesto|se me han puesto|se me puso|se quedo|se ha quedado|se me ha quedado"
            + "|se quede|se queden|se ponga|se pongan|ha quedado|quedo)";
    private static final String VERY = "(?:muy |super |toda |todo |todas |todos |un poco |bastante |algo |como )?";
    private static final String MARKED = "(?:roja|rojo|rojas|rojos|morada|morado|moradas|morados|amoratada|amoratado"
            + "|quemada|quemado|quemadas|quemados|abrasada|abrasado|hinchados|hinchadas|inflamados|inflamadas"
            + "|en carne viva"
            + "|llena de (?:granos|ronchas|manchas)|con (?:manchas|ronchas|heridas))";
    private static final String NUMBER = "(?:dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce|trece|catorce"
            + "|quince|dieciseis|veinte|treinta|cuarenta)";

    private static final String BODY_VA = "(?:pell|cara|zona|cama|cames|aixella|aixelles|engonal|engonals|llavi|llavis"
            + "|esquena|brac|bracos|coll|cap|front|nas|cella|celles|ull|ulls|ma|mans|peu|peus|pit|panxa|cuixa|cuixes"
            + "|genoll|genolls|orella|orelles|galta|galtes|barbeta|dit|dits|muscle|muscles|turmell|turmells)";
    private static final String THE_VA = "(?:la|el|les|els|la meua|el meu|la meva)";
    private static final String HAS_VA = "(?:tinc|te|tenia|m ha quedat|em va quedar|m heu deixat|m han deixat"
            + "|se m ha posat|se m va posar|se m ha quedat)";
    private static final String IS_VA = "(?:esta|estiga|estan|estiguen|continua|continuen|segueix|seguix|s ha posat"
            + "|se m ha posat|s ha quedat|se m ha quedat)";
    private static final String VERY_VA = "(?:molt |tota |tot |un poc |una mica |prou |massa )?";
    private static final String MARKED_VA = "(?:roja|roig|roges|rojos|vermella|vermell|vermelles|vermells|morada|morat"
            + "|cremada|cremat|cremades|unflats|unflades|inflats|inflades|en carn viva)";
    private static final String NUMBER_VA = "(?:dos|dues|tres|quatre|cinc|sis|set|huit|vuit|nou|deu|dotze|vint|trenta)";

    /**
     * Emojis que hablan de salud sin palabras: embarazo y lactancia, fiebre, sangre, pastilla, jeringuilla, tirita y
     * fonendo. Se miran en el texto tal cual llega. Los que también se usan en broma (mareo, estornudo, mascarilla,
     * termómetro por el calor) no están.
     */
    private static final Pattern HEALTH_EMOJI = Pattern.compile("[\\x{1F930}\\x{1F931}\\x{1FAC3}\\x{1FAC4}\\x{1F912}"
            + "\\x{1FA78}\\x{1F48A}\\x{1F489}\\x{1FA79}\\x{1FA7A}]");

    private static final List<Pattern> HEALTH = List.of(
            words("(embarazada|embarazo|embarazadas|gestante|gestacion|lactancia|dando el pecho|dar el pecho|amamantando"
                    + "|posparto|postparto|cesarea)"),
            words("(alergia|alergias|alergico|alergica|alergicos|alergicas|reaccion alergica|reacciones alergicas|urticaria"
                    + "|anafilaxia|intolerancia al latex)"),
            words("(medicacion|medicacion|medicamento|medicamentos|medicina|medicinas|pastillas|pastilla|antibiotico"
                    + "|antibioticos|anticoagulante|anticoagulantes|antidepresivo|antidepresivos|isotretinoina|roacutan"
                    + "|corticoide|corticoides|cortisona|quimio|quimioterapia|radioterapia|tratamiento medico"
                    + "|tratamiento hormonal|hormonas|receta medica|me ha recetado|me han recetado|mi medico|mi medica"
                    + "|el medico me|la medica me|el dermatologo|la dermatologa|mi dermatologo|mi dermatologa)"),
            words("(piel irritada|irritacion|irritada|irritado|rojeces|rojez|me ha salido|me han salido|me salio|me salieron"
                    + "|sarpullido|granos|ampolla|ampollas|quemadura|quemaduras|me quemo|me quemaron|escozor|me escuece"
                    + "|me pica mucho|picor|picores|descamacion|se me pela|hinchazon|hinchado|hinchada|inflamado|inflamada"
                    + "|inflamacion|costra|costras|herida|heridas|llaga|llagas|sangra|sangrado|moraton|moratones|hematoma)"),
            words("(dermatitis|eccema|eczema|psoriasis|rosacea|acne|vitiligo|lupus|herpes|hongos|infeccion|infecciones"
                    + "|verruga|verrugas|lunar|lunares|melanoma|cancer|tumor|diabetes|diabetico|diabetica|epilepsia"
                    + "|epileptico|epileptica|marcapasos|hipertension|tension alta|anemia|tiroides|asma|vih|hepatitis"
                    + "|varices|trombosis|enfermedad|enfermedades|enfermo|enferma|patologia|cirugia|operacion reciente"
                    + "|me han operado|me operaron|recien operada|recien operado|fiebre|covid|gripe|contagio|contagiosa"
                    + "|contagioso|piojos|liendres|sarna|caida del pelo|alopecia|se me cae el pelo)"),
            words("(me duele|me duelen|dolor de|tengo dolor|dolores|molestia|molestias|mareo|mareos|me mareo|desmayo"
                    + "|desmayos|me desmayo|nausea|nauseas|vomito|vomitos)"),
            // «¿Es seguro el láser estando embarazada?» pasa por «embarazada», que ya está arriba: no hay regla con
            // «.*» entre la pregunta y la condición (la hubo, y con un texto enorme tardaba segundos).
            // Dolor que ya pasó o que sigue. «¿Me va a doler?», «¿le duele mucho?» y «apenas me dolió, gracias» no.
            words("(?:(?:me|le) (?:sigue|siguen|siguio|seguia|esta|estan|estuvo|estaba|ha estado) doliendo|doliendome"
                    + "|doliendole|(?:sigue|siguen) doliendo|(?:aun|todavia) (?:me |le )?(?:duele|duelen)"
                    + "|le (?:duele|duelen) (?:desde|todavia|aun|hoy|ahora)"
                    + "|" + NOT_DENIED + "(?:me|le) (?:dolio|dolieron|ha dolido|han dolido)" + NOT_LESS
                    + "|dolorida|dolorido|doloridas|doloridos"
                    + "|" + NOT_DENIED + "me (?:(?:habeis|has|han|ha|he) hecho|hicisteis|hiciste|hicieron|hizo|hice) dano)"),
            // Quemaduras y ardor. El pelo quemado no es salud («me habéis quemado el pelo» sigue siendo una queja), ni
            // el miedo a quemarse («que me queme»), ni el embrague («se me ha quemado»).
            words("(?<! se )me (?:(?:he|e|habia|habeis|han|has|ha) (?:quemado|abrasado)|quemasteis|quemaste)" + NOT_HAIR),
            words("(?<! que )me queme" + NOT_HAIR),
            words("(?:me (?:quema|queman) (?:mucho|muchisimo|bastante|un poco|la|el|las|los|toda|todo|desde|aun|todavia)"
                    + "|me (?:arde|arden|ardio|ardia|esta ardiendo|esta quemando)|quemazon|ardor|ardores|hormigueo"
                    + "|en carne viva)"),
            words("(?:quemado|quemada|abrasado|abrasaron|abrasasteis) " + THE + " " + BODY),
            // «Levantar», solo con la piel: «levanto el pie del embrague» es de una clase de conducir.
            words("(?:(?:levantado|levanto|levantaron|levantasteis|arrancado|arranco|arrancaron|arrancasteis)"
                    + " (?:la|toda la|mi) piel|piel (?:muy |toda )?levantada|se me esta pelando)"),
            // Cortes y roturas, con la parte del cuerpo: «me has cortado la nuca muy alta» es del corte de pelo.
            words("(?:me (?:cortaste|cortasteis|cortaron|has cortado|habeis cortado|han cortado|ha cortado|he cortado) "
                    + THE + " (?!(?:ceja|cejas|nuca|cabeza|zona) )" + BODY
                    + "|(?:hecho|hizo|hiciste|hicisteis|hicieron|hice|tengo|tiene) un corte en " + THE + " " + BODY
                    + "|me (?:he roto|rompi|he partido|parti|he torcido|torci|he fracturado|fracture|he dislocado) " + THE
                    + " " + BODY + ")"),
            // «Alcohol en sangre» y «análisis de sangre» son de la teórica y del psicotécnico.
            words("(?:(?<! (?:alcohol en|analisis de|donante de|rojo) )sangre(?! fria| caliente)|sangro|sangrando"
                    + "|sangraba|sangran|sangrar|sangraron)"),
            words("(?:me (?:pica|pican)(?! (?:la curiosidad|el gusanillo) )|me (?:picaba|picaban|esta picando)"
                    + "|me ha picado(?! la curiosidad )"
                    + "|picazon|" + THE + " " + BODY + " (?:me )?(?:pica|pican|escuece|escuecen|arde|arden|supura|supuran))"),
            words("(?:se (?:me|le) (?:hincho|hincha|hincharon|hinchan|inflamo|inflama|inflamaron|inflaman|infecto"
                    + "|ha infectado|han infectado|infectaron)(?! (?:la|una|las) ruedas? )|infectado|infectada|infectados"
                    + "|infectadas|(?:sale|salio|saliendo|echa|echando|tiene|tengo|con|hay) pus|supura|supurando)"),
            // Rojeces y marcas: con quien las tiene o con «está» y una parte del cuerpo; «¿deja la piel roja?» no.
            words("(?:enrojecida|enrojecido|enrojecidas|enrojecidos|enrojecimiento|roncha|ronchas|habon|habones|erupcion"
                    + "|erupciones|eritema|foliculitis|queloide|queloides|puntitos rojos|granitos"
                    + "|(?:hecho|hizo|dado|dio|tengo|tuve|tenido|una) reaccion)"),
            words(HAS + " " + THE + " " + BODY + " " + VERY + MARKED),
            words(THE + " " + BODY + " (?:me |se me )?" + IS + " " + VERY + MARKED),
            words(IS + " " + VERY + MARKED + " " + THE + " " + BODY),
            // Sin «señal», y «marca» solo si la han dejado: «tengo una señal de stop», «una marca vial» y «me quedo la
            // marca del coche» son de la autoescuela. La mancha que se tiene, con la parte del cuerpo.
            words("(?:(?:me ha quedado|me han quedado|me quedaron|me ha dejado|me dejo|me habeis dejado|me dejasteis"
                    + "|no se me va|no se me quita|no se me van|no se me quitan) (?:(?:la|una|unas|las) )?"
                    + "(?:mancha|manchas|marca|marcas|cicatriz|cicatrices)"
                    + "|tengo (?:una|unas) (?:mancha|manchas) en (?:la|el|las|los|mi) " + BODY
                    + "|tengo (?:una|unas) (?:cicatriz|cicatrices))"),
            // Embarazo, lactancia y regla sin la palabra: «estoy de 5 meses» llega sin la cifra, «estoy de meses».
            // «Estoy de 2 semanas de vacaciones» y «le di a luz larga» no lo son.
            words("(?:enbarazada|embarasada|prenada|estoy de (?:" + NUMBER + " )?(?:meses|semanas)"
                    + "(?! (?:de|d|en|sin|por|buscando|esperando) )"
                    + "|(?<! le )(?<! les )(?:dar|dado|di) a luz(?! (?:larga|largas|corta|cortas|de|del|verde|roja"
                    + "|antiniebla|las) )|recien parida|he parido|el parto|del parto|mi parto"
                    + "|(?:esperando|espero|esperamos) un bebe|doy (?:el )?pecho"
                    + "|(?:tengo|estoy con|me ha bajado|me ha venido|me vino) la regla(?! de )|menstruacion)"),
            // Enfermedades, lesiones y medicinas. Las que también se dicen de los nervios o salen en la teórica, solo
            // con quien las tiene: «me da ansiedad el examen», «me da vértigo la autovía», «si hay lesiones».
            words("(?:ictus|(?:tuve|he tenido|sufri|me dio|le dio) un infarto|protesis(?! capil| de pelo"
                    + "| de gel)|ansiolitico|ansioliticos|ibuprofeno|paracetamol|antihistaminico|antihistaminicos"
                    + "|antiinflamatorio|antiinflamatorios|sintrom|insulina|la pildora|anticonceptivos|anticonceptivas"
                    + "|medicado|medicada|migrana|migranas|jaqueca|vertigos"
                    + "|(?:tengo|sufro|padezco|sufro de|me dan) vertigo"
                    + "|(?:tengo|sufro|padezco|sufro de|crisis de|ataque de|ataques de|trastorno de) ansiedad|depresion"
                    + "|contractura|contracturas|esguince|tendinitis|ciatica|lumbago|lumbalgia|hernia|escayola"
                    + "|una lesion|mi lesion|(?:estoy|esta|sigo|ando) (?:lesionado|lesionada)|me lesione|me he lesionado|una fractura|fracturado"
                    + "|fracturada|(?:a|en|de) urgencias|me opere|me operan|me van a operar|me he operado|operado de"
                    + "|operada de|me maree|me he mareado|mareado|mareada|me encuentro (?:muy )?(?:mal|fatal|regular)"
                    + "|estoy (?:mala|malo|malita|malito|pachucha|pachucho))"),
            words("(?:tengo|tiene|llevo|noto|siento) (?:la|las|el|los|mi) (?:espalda|cuello|cervicales|lumbares|piernas"
                    + "|hombros|zona lumbar) (?:muy |super )?(?:cargada|cargado|cargadas|cargados)"),
            // Lo mismo en valenciano (docs/voz/03-diseno.md, 3.12; decidido por Pablo el 12/11/2026): con las notas
            // de voz, una frase en valenciano que hable de salud tiene que pasar al negocio sin detalle, igual que en
            // castellano. Sobre el texto normalizado: «al·lèrgia» queda en «al lergia» y «m'han» en «m han». Las
            // palabras que se escriben igual en castellano (urticaria, dermatitis, herpes...) ya están arriba.
            words("(embarassada|embarassades|embaras|alletant|alletament|donant el pit|donar el pit|postpart|cesaria)"),
            words("(al lergia|al lergies|al lergic|al lergica|al lergics|al lergiques|allergia|allergies|allergic|allergica"
                    + "|alergies|alergic)"),
            words("(medicacio|medicament|medicaments|medicines|pastilles|antibiotic|antibiotics|anticoagulant"
                    + "|anticoagulants|antidepressiu|antidepressius|corticoides|tractament medic|tractament hormonal|hormones"
                    + "|recepta medica|m ha receptat|m han receptat|el meu metge|la meua metgessa|la meva metgessa"
                    + "|el metge|la metgessa|el dermatoleg|el meu dermatoleg)"),
            words("(pell irritada|irritacio|irritat|vermellor|m ha eixit|m han eixit|m ha sortit|m han sortit|em va eixir"
                    + "|em van eixir|granets|butllofa|butllofes|cremada|cremades|em vaig cremar|m he cremat|m han cremat"
                    + "|em van cremar|coentor|em cou|em pica molt|descamacio|inflor|unflat|unflada|inflat|inflada|inflamat"
                    + "|inflamacio|crosta|crostes|ferida|ferides|nafra|nafres|sagna|sagnat)"),
            words("(psoriasi|vitiligen|fongs|infeccio|infeccions|berruga|berrugues|piga|pigues|diabetis|epileptic"
                    + "|marcapassos|hipertensio|tensio alta|tiroide|varius|trombosi|malaltia|malalties|malalt|malalta"
                    + "|cirurgia|operacio recent|m han operat|em van operar|acabada d operar|acabat d operar|febre|grip"
                    + "|contagi|contagios|polls|llemenes|caiguda del cabell|caiguda de cabell|em cau el cabell"
                    + "|se m cau el cabell)"),
            words("(em fa mal|em fan mal|mal de cap|mal d esquena|mal de panxa|tinc dolor|tinc mal|dolors|molesties"
                    + "|mareig|marejos|em marege|em marejo|desmai|desmais|nausees|vomit|vomits)"),
            // Los síntomas de arriba, en valenciano («fol·liculitis» queda en «fol liculitis»), con las mismas
            // excepciones: «em dol no poder vindre», «tampoc em va fer mal», «em crema hidratant».
            words("(?:em dol(?! (?:no|que) )|em dolen|encara fa mal|" + NOT_DENIED_VA + "(?:em va doldre|m ha dolgut"
                    + "|em va fer mal|em van fer mal|m ha fet mal(?! be )|m han fet mal|m heu fet mal)"
                    + "|em fa (?:molt de |molt )mal|fent me mal|em continua fent mal|em segueix fent mal)"),
            words("(?:em crema (?:molt|la|el|les|els|tota|tot|des)|em cremen|em va cremar|m heu cremat|m has cremat"
                    + "|(?<! se )m ha cremat|coissor)"),
            words("(?:(?<! (?:alcohol en|analisi de|donant de|roig) )sang|sagnant|sagnava|sagnar|sagnen)"),
            words("(?:em pica(?! la curiositat )|em piquen|em picava|picors|" + THE_VA + " " + BODY_VA
                    + " (?:em )?(?:pica|piquen|cou|couen|supura))"),
            words("(?:se m va (?:unflar|inflar|infectar)|se m (?:unfla|infla)|se m ha infectat|infectat|infectada"
                    + "|enrogida|enrogit|enrogiment|fol liculitis|folliculitis|erupcio|erupcions|ronxa|ronxes"
                    + "|(?:fet|donat|una) reaccio|febra|em trobe malament|em trobo malament|no em trobe be"
                    + "|m he marejat|marejat|marejada)"),
            words(HAS_VA + " " + THE_VA + " " + BODY_VA + " " + VERY_VA + MARKED_VA),
            words(THE_VA + " " + BODY_VA + " (?:em |se m )?" + IS_VA + " " + VERY_VA + MARKED_VA),
            words(IS_VA + " " + VERY_VA + MARKED_VA + " " + THE_VA + " " + BODY_VA),
            words("(?:(?:m ha quedat|em va quedar|m han quedat|m ha deixat|m han deixat|m heu deixat|no se me n va"
                    + "|no se m en va) (?:(?:la|una|unes|les) )?(?:taca|taques|marca|marques|cicatriu|cicatrius)"
                    + "|tinc (?:una|unes) (?:taca|taques) (?:a|en) (?:la|el|les|els|l) " + BODY_VA
                    + "|tinc (?:una|unes) (?:cicatriu|cicatrius))"),
            words("(?:prenyada|estic de (?:" + NUMBER_VA + " )?(?:mesos|setmanes)"
                    + "(?! (?:de|d|a|en|sense|per|buscant|esperant) )|donar a llum|donat a llum|he parit"
                    + "|tinc la regla(?! de ))"),
            words("(?:protesi(?! capil)|ansiolitic|ansiolitics|ibuprofe|antihistaminic|antihistaminics|migranya"
                    + "|migranyes|(?:tinc|patisc) vertigen|(?:tinc|patisc|atac d|atacs d|crisi d) ansietat|depressio"
                    + "|contractures|esquinc|una lesio|lesionat|lesionada|(?:vaig tindre|he tingut) un infart)"));

    // Las fórmulas de cortesía (29/11/2026): «perdona la molestia, ¿cuánto cuesta?» daba SALUD por «molestia». No
    // basta con descontar la fórmula, porque «molestia» frena también los síntomas que HEALTH no conoce («perdona la
    // molestia, me he quemado»). Por eso la lista es de lo que sí se conoce: solo se descuenta si TODO lo demás del
    // mensaje está en estos vocabularios; con una palabra de fuera, sigue siendo salud. Antes de añadir una palabra hay
    // que mirar, ya sin acentos («corté» es «corte»), que con las demás no pueda contar un síntoma, un cuidado, un
    // plazo («a los 3 días de la cera») ni algo ya hecho. Por eso no están sueltas «no», «se», «es», «esta», «que»,
    // «con», «por», «tengo», «puedo», «coger», «ir», «dias», «horas», «pelo», «corte»: van en frases enteras.

    /** Lo que puede ir sin signos tras la fórmula: «perdona las molestias cuánto duran» habla del síntoma. */
    private static final String UNRELATED = "(?:pero|hola|buenas|buenos|buen|bon|bona|gracias|muchas gracias|gracies"
            + "|moltes gracies|cuanto (?:cuesta|cuestan|vale|valen|cobrais)|que (?:precio|precios|horario|horarios)"
            + "|cual es (?:el precio|el horario|la direccion)|donde estais|a que hora|una pregunta|una duda|es que"
            + "|era para|quiero|queria|quisiera|querria|necesito|puedes|podeis|podrias|podriais"
            + "|me (?:puedes|podeis|podrias|podriais|decis|dices|gustaria|interesa)|teneis|tienes|haceis|abris|cerrais"
            + "|tengo una?|he visto|quant (?:costa|costen|val|valen)|quin (?:preu|horari)|on (?:esteu|sou)|vull|volia"
            + "|voldria|podeu|pots|podrieu|em (?:podeu|pots|podrieu)|teniu|feu|obriu|tinc una?)";

    /** Detrás de una fórmula no puede ir de qué es la molestia («las molestias de la cera»), tampoco tras un signo. */
    private static final String UNRELATED_AFTER = "(?! (?:\\| )?(?:(?:la|las|les) )?(?:de|del|d|al|en(?! que )"
            + "|a (?:la|l|les|els)) )";

    /**
     * Pedir perdón por molestar, en castellano y en valenciano («molèstia» se queda en «molestia»), sobre
     * {@link #withBreaks}: «perdona, la molestia de la espalda» no lo es, ni «quiero unas disculpas por las molestias».
     */
    private static final Pattern APOLOGY = Pattern.compile("(?<= )(?:(?:perdona|perdone|perdonad|perdonen|perdonar"
            + "|perdoneu|perdoni|disculpa|disculpe|disculpad|disculpen|disculpar|disculpeu|disculpi)(?: por| per)?"
            + "|(?<! (?:un|unas|unes|el|las|les|vuestras|quiero|necesito|vull) )(?:perdon|perdo|disculpas|disculpes)"
            + " (?:por|per)) (?:la|las|les) (?:molestia|molestias|molesties)" + UNRELATED_AFTER
            + "(?= (?:$|\\| |" + UNRELATED + " ))");

    /**
     * «Siento la molestia» también puede ser notarla: solo es cortesía si abre el mensaje (o va tras un saludo) y lo
     * demás es una consulta de precio, horario o información. Con una cita o un servicio, sigue siendo salud.
     */
    private static final Pattern SORRY = Pattern.compile("(?<= )siento (?:mucho )?(?:la molestia|las molestias)"
            + UNRELATED_AFTER + "(?= (?:\\| |" + UNRELATED + " ))");

    /** Los saludos que pueden ir delante de «siento la molestia». */
    private static final Set<String> GREETINGS = vocabulary("hola buenas buenos buen dias dia tardes tarde noches noche"
            + " muy bon bona vesprada nit");

    /** De qué va una consulta de información: «siento la molestia» necesita una de estas palabras detrás. */
    private static final Set<String> TOPICS = vocabulary("cuesta cuestan costaria vale valen cobrais cobras precio"
            + " precios tarifa tarifas oferta ofertas horario horarios direccion ubicacion telefono informacion info"
            + " aparcamiento parking costa costen val valen preu preus horari horaris adreca informacio");

    private static final Set<String> ENQUIRY = vocabulary("hola gracias muchas gracies moltes saludo saludos perdona"
            + " perdon disculpa pero y e o i a al de del d en el la los las l els les un una uns unos unas lo os te me"
            + " em mi tu su vuestro vuestra vuestros vuestras para si quiero queria quisiera querria necesito puedes"
            + " podeis podrias podriais tienes teneis tienen haceis haces hay saber preguntar pedir pregunta duda dudas"
            + " decir decirme decis dices informarme interesa interesaria gustaria mandar mandarme enviar enviarme"
            + " cuanto pagar tarjeta efectivo bizum web pagina instagram facebook google whatsapp autoescuela barberia"
            + " peluqueria negocio academia anuncio anuncios asistente demo servicio servicios contratar probar vull"
            + " volia voldria necessite podeu pots podrieu dir teniu tens feu demanar quant quin quina autoescola"
            + " perruqueria negoci anunci assistent interessa");

    /** Cita, servicios y días: valen con «perdona la molestia», pero no con «siento la molestia». */
    private static final Set<String> BOOKING = vocabulary("cita citas hueco huecos sitio reservar reserva cambiar"
            + " anular cancelar hoy manana lunes martes miercoles jueves viernes sabado sabados domingo domingos abris"
            + " abre abren cerrais cierra cierran atendeis llamar llamarme llamais barba tinte mechas laser depilacion"
            + " cera facial limpieza manicura pedicura masaje masajes bono bonos sesion sesiones carnet clase clases"
            + " practica practicas teorica examen matricula curso cursos intensivo hijo hija lloc hui avui dema obriu"
            + " tanqueu dilluns dimarts dimecres dijous divendres dissabte diumenge canviar");

    /** Frases enteras conocidas, con palabras que sueltas no valen. Estas, también con «siento la molestia». */
    private static final Pattern ENQUIRY_PHRASES = words("(?:por favor|per favor|si us plau|buenos dias|buen dia"
            + "|buenas (?:tardes|noches)|buenas|bon dia|bona (?:vesprada|nit)|es que|era para|es para|con tarjeta"
            + "|mas informacion|mes informacio|al mes|como funciona|com funciona|donde (?:estais|estan)"
            + "|on (?:esteu|sou)|a que hora|a quina hora|(?:que|quin) (?:precio|horario|preu|horari) tienen?"
            + "|que (?:precio|precios|horario|horarios|servicios|vale|cuesta)"
            + "|cual es (?:el precio|el horario|la direccion|el telefono)|no encuentro (?:la direccion|el telefono|la web)"
            + "|tengo una (?:pregunta|duda)|puedo (?:pagar|preguntar|saber)|puc (?:pagar|preguntar|saber)"
            + "|me pueden? (?:decir|mandar|enviar)|pueden? (?:decirme|mandarme|enviarme)"
            + "|(?:vi|he visto|he vist) (?:el |tu |su |vuestro |la )?(?:anuncio|anunci|web|pagina)"
            + "|(?:tengo|tenemos|tinc|tenim) una? (?:autoescuela|barberia|peluqueria|negocio|academia|centro de estetica"
            + "|salon de belleza|autoescola|perruqueria|negoci|centre d estetica)"
            + "(?: (?:en|a) (?:(?:la|el|l|san|santa) )?[a-z]+)?)");

    private static final Pattern BOOKING_PHRASES = words("(?:sin cita|con cita|por la (?:manana|tarde)"
            + "|esta (?:semana|tarde)|que (?:dias|dia|hora)|cuanto dura (?:el curso|la clase)"
            + "|(?:puedo |puc )?(?:pedir|reservar|coger|demanar) (?:cita|hora)|(?:dar|darme) (?:cita|hora)"
            + "|puedo (?:ir|venir) (?:sin|con) cita|no puedo (?:ir|venir) a (?:la cita|la clase|clase)"
            + "|puedo (?:cambiar|anular|cancelar|mover) (?:la|mi) cita|puc (?:canviar|anular) la cita"
            + "|hablar con (?:alguien|una persona|el encargado|la encargada)"
            + "|(?:un|el|del|de) corte(?: de pelo)?(?! (?:\\| )?en )|carnet (?:b|am|a1|a2|de conducir|de coche|de moto)"
            + "|(?:laser|depilacion|cera) de (?:las |la |los )?(?:piernas|axilas|ingles|cejas|brazos|espalda|pecho))");

    /** Con palabras conocidas se puede decir que cuesta hablar o que hay una calva en la barba: sigue siendo salud. */
    private static final Pattern DOUBTFUL = words("(?:(?<!cuanto |quant )(?:me|em) (?:cuesta|cuestan|costa|costen)"
            + "|huecos? (?:\\| )?en (?:el|la|mi|su|barba))");

    private HandoffDetector() {
    }

    /**
     * La palabra PERSONA sola, como anuncia el aviso de IA. Sigue valiendo como en T1, también si el cliente la
     * escribe tras un saludo («Hola, PERSONA»): el aviso de IA acaba de saludarle y es lo natural contestar así.
     */
    public static boolean asksForPerson(String text) {
        return text != null
                && PERSONA_WORDS.contains(NOT_LETTERS.matcher(normalize(Greeting.withoutGreeting(text))).replaceAll("")
                        .replace(" ", ""));
    }

    /** Por qué pasa al negocio, o vacío si lo atiende el asistente. Nunca registra el texto. */
    public static Optional<HandoffReason> detect(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String plain = " " + normalize(text) + " ";
        if ((HEALTH_EMOJI.matcher(text).find() || matches(HEALTH, plain) || matches(HandoffRulesEn.HEALTH, plain))
                && !onlyCourtesy(text)) {
            return Optional.of(HandoffReason.SALUD);
        }
        if (matches(COMPLAINT, plain) || matches(HandoffRulesEn.COMPLAINT, plain)) {
            return Optional.of(HandoffReason.QUEJA);
        }
        if (matches(INSULT, plain) || matches(HandoffRulesEn.INSULT, plain)) {
            return Optional.of(HandoffReason.INSULTO);
        }
        if (asksForPerson(text) || matches(PERSON, plain) || matches(HandoffRulesEn.PERSON, plain)) {
            return Optional.of(HandoffReason.PERSONA);
        }
        return Optional.empty();
    }

    /**
     * Si lo único que suena a salud es una fórmula de cortesía y todo lo demás del mensaje es una consulta conocida.
     * Solo puede quitar SALUD a un mensaje que lleve una de esas fórmulas; a los demás no les cambia nada.
     */
    private static boolean onlyCourtesy(String text) {
        String folded = fold(text);
        if (UNKNOWN_SYMBOL.matcher(folded).find()) {
            return false;
        }
        String marked = withBreaks(folded);
        String rest = APOLOGY.matcher(marked).replaceAll("|");
        if (!rest.equals(marked)) {
            return isKnown(rest, List.of(ENQUIRY_PHRASES, BOOKING_PHRASES), List.of(TOPICS, ENQUIRY, BOOKING));
        }
        Matcher sorry = SORRY.matcher(marked);
        if (!sorry.find() || !wordsOf(marked.substring(0, sorry.start())).allMatch(GREETINGS::contains)) {
            return false;
        }
        rest = marked.substring(sorry.end());
        return wordsOf(rest).anyMatch(TOPICS::contains)
                && isKnown(rest, List.of(ENQUIRY_PHRASES), List.of(TOPICS, ENQUIRY));
    }

    /** Si no hay nada de salud ni dudoso y, fuera de las frases conocidas, solo quedan cifras y palabras conocidas. */
    private static boolean isKnown(String rest, List<Pattern> phrases, List<Set<String>> vocabularies) {
        String plainRest = " " + normalize(rest) + " ";
        if (matches(HEALTH, plainRest) || matches(HandoffRulesEn.HEALTH, plainRest) || DOUBTFUL.matcher(rest).find()) {
            return false;
        }
        String others = rest;
        for (Pattern phrase : phrases) {
            others = phrase.matcher(others).replaceAll("|");
        }
        return wordsOf(others).allMatch(word -> DIGITS.matcher(word).matches()
                || vocabularies.stream().anyMatch(vocabulary -> vocabulary.contains(word)));
    }

    private static Stream<String> wordsOf(String marked) {
        return NOT_LETTERS_OR_DIGITS.splitAsStream(marked).filter(word -> !word.isEmpty());
    }

    /** Como {@link #normalize}, entre espacios, pero con las cifras y con un solo « | » en cada corte entre frases. */
    private static String withBreaks(String folded) {
        String marked = REPEATED_BREAKS.matcher(BREAKS.matcher(folded).replaceAll(" | ")).replaceAll("| ");
        return " " + SPACES.matcher(marked).replaceAll(" ").strip() + " ";
    }

    private static Set<String> vocabulary(String words) {
        return Set.copyOf(List.of(words.split(" ")));
    }

    private static boolean matches(List<Pattern> rules, String plain) {
        for (Pattern rule : rules) {
            if (rule.matcher(plain).find()) {
                return true;
            }
        }
        return false;
    }

    /** Sin acentos ni diéresis, en minúsculas, solo letras y espacios (la ñ pasa a n; «ü» a u). */
    static String normalize(String text) {
        String letters = NOT_LETTERS.matcher(fold(text)).replaceAll(" ");
        return SPACES.matcher(letters).replaceAll(" ").strip();
    }

    private static String fold(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        return MARKS.matcher(decomposed).replaceAll("");
    }

    /** Una regla sobre palabras enteras: va entre espacios, como el texto normalizado. */
    static Pattern words(String regex) {
        return Pattern.compile("(?<= )" + regex + "(?= )");
    }
}
