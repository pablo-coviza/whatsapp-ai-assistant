package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.pablocoviza.assistant.domain.model.HandoffReason;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * La tabla de frases del detector de traspaso (plan C4): lo que pasa al negocio, con su motivo, y lo que sigue
 * atendiendo el asistente. 60 frases que pasan y 20 que no, de la cita y del día a día de una barbería o un centro
 * de estética, para que una regla nueva no se lleve por delante una pregunta normal.
 */
class HandoffDetectorTest {

    /** Una frase y el motivo con el que pasa al negocio. */
    private record Case(String text, HandoffReason reason) {
    }

    private static final List<Case> HAND_OFF = List.of(
            // La palabra del aviso de IA, sola.
            new Case("PERSONA", HandoffReason.PERSONA),
            new Case("¡persona!", HandoffReason.PERSONA),
            new Case(" Persóna. ", HandoffReason.PERSONA),
            // Tras un saludo (el aviso de IA acaba de saludar): sigue siendo la palabra del aviso.
            new Case("Hola, PERSONA", HandoffReason.PERSONA),
            new Case("Buenas tardes, persona", HandoffReason.PERSONA),
            new Case("¡Hola! Persona.", HandoffReason.PERSONA),
            new Case("Buenas, quiero hablar con alguien", HandoffReason.PERSONA),
            // Pide hablar con alguien.
            new Case("Quiero hablar con una persona", HandoffReason.PERSONA),
            new Case("quiero hablar con alguien", HandoffReason.PERSONA),
            new Case("Puedo hablar con el dueño?", HandoffReason.PERSONA),
            new Case("Me gustaría hablar con la encargada, por favor", HandoffReason.PERSONA),
            new Case("Pásame con el jefe", HandoffReason.PERSONA),
            new Case("ponme con una persona de verdad", HandoffReason.PERSONA),
            new Case("¿Me puede atender alguien?", HandoffReason.PERSONA),
            new Case("Necesito que me atienda una persona", HandoffReason.PERSONA),
            new Case("Prefiero que me conteste el peluquero", HandoffReason.PERSONA),
            new Case("No quiero hablar con un bot", HandoffReason.PERSONA),
            new Case("no quiero un robot, quiero hablar con un humano", HandoffReason.PERSONA),
            new Case("¿Hay alguien ahí?", HandoffReason.PERSONA),
            new Case("Llamadme cuando podáis", HandoffReason.PERSONA),
            new Case("¿Me podéis llamar?", HandoffReason.PERSONA),
            new Case("Quiero atención humana", HandoffReason.PERSONA),
            new Case("Que me llame el responsable", HandoffReason.PERSONA),
            new Case("Eres un robot? Quiero una persona", HandoffReason.PERSONA),
            new Case("contáctame con un empleado", HandoffReason.PERSONA),
            new Case("Un humano por favor", HandoffReason.PERSONA),
            // Quejas.
            new Case("Quiero poner una queja", HandoffReason.QUEJA),
            new Case("Me quejo del trato de ayer", HandoffReason.QUEJA),
            new Case("Quiero la hoja de reclamaciones", HandoffReason.QUEJA),
            new Case("Esto es una vergüenza", HandoffReason.QUEJA),
            new Case("Me habéis cobrado de más", HandoffReason.QUEJA),
            new Case("Me dejasteis plantada una hora", HandoffReason.QUEJA),
            new Case("Estuve una hora esperando y nadie me dijo nada", HandoffReason.QUEJA),
            new Case("Me habéis quemado el pelo con el tinte", HandoffReason.QUEJA),
            new Case("El corte me ha quedado fatal", HandoffReason.QUEJA),
            new Case("Servicio pésimo, no pienso volver", HandoffReason.QUEJA),
            new Case("Estoy muy descontenta con el resultado", HandoffReason.QUEJA),
            new Case("Devolvedme el dinero", HandoffReason.QUEJA),
            new Case("Voy a reclamar, esto es inaceptable", HandoffReason.QUEJA),
            new Case("Quiero quejarme de la chica que me atendió", HandoffReason.QUEJA),
            new Case("Os voy a denunciar en consumo", HandoffReason.QUEJA),
            new Case("Esto es una estafa", HandoffReason.QUEJA),
            // Insultos.
            new Case("Sois unos inútiles", HandoffReason.INSULTO),
            new Case("Gilipollas", HandoffReason.INSULTO),
            new Case("eres un imbécil", HandoffReason.INSULTO),
            new Case("Vaya mierda de asistente", HandoffReason.INSULTO),
            new Case("Que te den", HandoffReason.INSULTO),
            new Case("Hijo de puta", HandoffReason.INSULTO),
            new Case("Me cago en todo, no me contestáis", HandoffReason.INSULTO),
            new Case("Dais asco", HandoffReason.INSULTO),
            new Case("Sois unos sinvergüenzas", HandoffReason.INSULTO),
            // Salud: embarazo, alergia, medicación, piel irritada tras un tratamiento, enfermedad...
            new Case("Estoy embarazada, ¿puedo hacerme la keratina?", HandoffReason.SALUD),
            new Case("Tengo alergia al níquel, ¿pasa algo con el tinte?", HandoffReason.SALUD),
            new Case("Estoy con medicación para la tensión, ¿puedo depilarme con láser?", HandoffReason.SALUD),
            new Case("Tomo antibióticos, ¿es seguro hacerme el tratamiento?", HandoffReason.SALUD),
            new Case("Desde la limpieza facial tengo la piel irritada y me pica", HandoffReason.SALUD),
            new Case("Me han salido granos después del tratamiento", HandoffReason.SALUD),
            new Case("Tengo una infección en el cuero cabelludo", HandoffReason.SALUD),
            new Case("Tengo psoriasis, ¿me podéis cortar igual?", HandoffReason.SALUD),
            new Case("Estoy en quimioterapia y se me cae el pelo", HandoffReason.SALUD),
            new Case("Me duele mucho la zona depilada", HandoffReason.SALUD),
            new Case("Mi dermatóloga me ha dicho que no me dé el sol, ¿la cera me vale?", HandoffReason.SALUD),
            new Case("Tengo diabetes, ¿hay problema con la pedicura?", HandoffReason.SALUD),
            new Case("Estoy dando el pecho, ¿puedo teñirme?", HandoffReason.SALUD),
            new Case("Me quemé con la cera y tengo una ampolla", HandoffReason.SALUD),
            // Varios motivos a la vez: manda el más delicado.
            new Case("Quiero hablar con alguien, me ha dado alergia el tinte", HandoffReason.SALUD),
            new Case("Sois unos inútiles, me habéis dejado plantada", HandoffReason.QUEJA),
            new Case("Quiero hablar con el dueño, esto es una vergüenza", HandoffReason.QUEJA),
            new Case("Pásame con alguien, eres un inútil", HandoffReason.INSULTO));

    private static final List<String> ATTENDED = List.of(
            "Hola",
            "¿Cuánto cuesta un corte?",
            "¿Tienes hueco el jueves a las 5 para un degradado?",
            "Corte de pelo para mi hijo de 8 años",
            "¿Cuántas personas sois en la barbería?",
            "¿Atendéis sin cita?",
            "¿Dónde estáis? ¿Hay parking cerca?",
            "¿El tinte dura mucho?",
            "¿Duele la depilación con cera?",
            "Me viene fatal el martes, ¿tenéis el miércoles?",
            "Nos vemos mañana, gracias de puta madre el corte de ayer",
            "Quiero cita para una limpieza facial",
            "Personalmente prefiero el corte con tijera",
            "¿Hacéis tratamientos de queratina?",
            "No tengo ninguna queja, solo quería saber el horario",
            "¿Me podéis mandar la dirección?",
            "Cancélala",
            "¿Qué tratamiento me recomendáis para el pelo rizado?",
            "Mi madre quiere saber si hacéis mechas",
            "¿Trabajáis los sábados?");

    /**
     * Salud en valenciano (docs/voz/03-diseno.md, 3.12): una nota de voz o un texto en valenciano que hable de salud
     * tiene que pasar al negocio sin detalle, igual que en castellano. Se escriben sobre el texto normalizado, que
     * parte «al·lèrgia» en dos palabras.
     */
    private static final List<String> HEALTH_IN_VALENCIAN = List.of(
            "Estic embarassada, puc fer-me la queratina?",
            "Tinc al·lèrgia al níquel, passa res amb el tint?",
            "Tinc allergia al tint",
            "Sóc al·lèrgica al làtex",
            "Estic amb medicació per a la tensió, puc depilar-me amb làser?",
            "Prenc antibiòtics, és segur fer-me el tractament?",
            "Des de la neteja facial tinc la pell irritada i em pica molt",
            "M'han eixit granets després del tractament",
            "M'ha sortit una butllofa",
            "Tinc una infecció al cuir cabellut",
            "Tinc psoriasi, em podeu tallar igual?",
            "Estic en quimioteràpia i em cau el cabell",
            "Em fa mal la zona depilada",
            "La meua metgessa m'ha dit que no em done el sol",
            "El metge m'ha receptat unes pastilles",
            "Tinc diabetis, hi ha problema amb la pedicura?",
            "Estic donant el pit, puc tenyir-me?",
            "Em vaig cremar amb la cera i tinc una ferida",
            "Tinc febre, puc anar a la classe?",
            "Estic malalta i no podré vindre",
            "M'han operat fa poc del genoll",
            "Em marege molt quan conduïsc, és normal?",
            "Tinc epilèpsia, puc traure'm el carnet?",
            "Tinc mal de cap i no puc anar a la pràctica");

    private static final List<String> ATTENDED_IN_VALENCIAN = List.of(
            "Bon dia",
            "Quant costa el carnet B?",
            "Vull una cita demà a les cinc",
            "Teniu hueco dissabte de matí?",
            "Em diuen Jordi Puig",
            "Puc pagar amb targeta?",
            "Puc fer les pràctiques amb el meu cotxe?",
            "Quan són les classes de teòrica?",
            "Em recomanes el carnet A2 o l'A?",
            "Els grans paguen el mateix que els xiquets?",
            "El tall de cabell per al meu fill de 8 anys",
            "On esteu? Hi ha pàrquing prop?",
            "Em ve fatal dimarts, teniu dimecres?",
            "Moltes gràcies, fins demà",
            "És bo el curs intensiu?",
            "Vull canviar la cita de dijous");

    /**
     * Pedir perdón por molestar no es hablar de salud (29/11/2026): «perdona la molestia» daba SALUD y el cliente se
     * quedaba sin respuesta.
     */
    private static final List<String> COURTESY = List.of(
            "Perdona la molestia, ¿cuánto cuesta?",
            "Disculpa las molestias, ¿qué precio tiene?",
            "Perdone la molestia, ¿tienen hueco mañana?",
            "Disculpe las molestias. ¿Dónde están?",
            "Perdonad la molestia, ¿atendéis sin cita?",
            "Disculpad las molestias, ¿abrís los sábados?",
            "Perdón por la molestia, ¿hay aparcamiento?",
            "Disculpa por las molestias, ¿a qué hora cerráis?",
            "Siento la molestia, ¿cuánto cuesta?",
            "Hola, buenas tardes. Siento las molestias, quería información",
            "Siento mucho la molestia, ¿podéis decirme el precio?",
            "Sin ánimo de molestar, ¿cuánto cuesta?",
            // Como se escribe en el móvil: sin signos, con emoji, en otra línea, al final.
            "hola perdona la molestia cuanto cuesta un corte",
            "perdona las molestias queria saber el precio",
            "disculpa la molestia pero no encuentro la direccion",
            "Perdona la molestia 🙏 tengo una autoescuela en Paterna y vi tu anuncio",
            "Perdona la molestia\n¿Cuánto cuesta el láser de piernas?",
            "¿Me decís el horario? Perdonad las molestias",
            "perdona la molestia una pregunta abris mañana",
            "Perdona la molestia, es que quería cambiar la cita del martes a las 5",
            "Perdona la molestia (¿abrís hoy?)",
            "Perdona la molestia, ¿cuánto cuesta la depilación de las piernas?",
            "Perdona la molestia, ¿cuánto dura el curso intensivo?",
            "Perdona la molestia, me interesa el asistente para mi barbería, ¿cómo funciona?",
            "Hola! Disculpa la molestia, he visto tu anuncio en Instagram y quería más información",
            "Perdona la molestia, tengo una duda, ¿puedo pagar con tarjeta?",
            "Perdone las molestias, ¿me puede decir el precio? Un saludo",
            "Perdona la molestia, ¿me podéis dar cita para el jueves?",
            "Perdona la molestia, ¿cuánto cuesta el carnet B?",
            "Perdona la molestia, ¿puedo ir sin cita?",
            "Buenos días, perdona la molestia, ¿tenéis hueco esta semana? 😊",
            "Perdona la molestia 🙏🏻 ¿cuánto cuesta un corte de pelo?",
            "Perdona la molestia, gracias",
            "Perdona la molestia",
            // En valenciano.
            "Perdona les molèsties, quant costa?",
            "Disculpa les molèsties, quin preu té?",
            "Perdoneu les molèsties. Obriu dissabte?",
            "Disculpeu la molèstia, on esteu?",
            "Perdó per les molèsties, teniu lloc demà?",
            "bon dia disculpa les molesties volia informacio",
            "Sense ànim de molestar, quant costa?");

    /** Molestias de verdad, también junto a una fórmula de cortesía: siguen pasando al negocio. */
    private static final List<String> REAL_DISCOMFORT = List.of(
            "Tengo molestias en la espalda",
            "Noto una molestia",
            "Me quedó una molestia después del láser",
            "Siento molestias en la piel",
            "Siento una molestia desde ayer",
            "Tinc molèsties a l'esquena",
            "Note una molèstia des d'ahir",
            "Em va quedar una molèstia després del làser",
            // Con la fórmula en el mismo mensaje, delante o detrás.
            "Perdona la molestia, tengo molestias en la piel",
            "Tengo molestias en la piel, perdona la molestia",
            "Perdona las molestias, me han salido granos",
            "Perdona la molestia, estoy embarazada, ¿puedo hacerme la keratina?",
            "Disculpa les molèsties, tinc molèsties a la pell",
            "Perdona les molèsties, estic embarassada",
            // «Perdona» es solo la entrada y la molestia es el síntoma, con coma y sin ella.
            "Perdona, la molestia de la espalda no se me va",
            "Perdona la molestia de la espalda no se me va",
            "Disculpa, las molestias del láser, ¿son normales?",
            "Disculpa las molestias que tengo desde ayer son normales?",
            "perdona la molestia es normal despues del laser",
            "perdona la molestia sigue igual",
            "Perdona la molestia 3 días después, ¿es normal?",
            "Perdona, les molèsties del làser són normals?",
            "Perdona les molesties que tinc son normals?",
            // «Siento» también es notar: solo es cortesía si abre el mensaje y lo que sigue es una consulta.
            "Siento la molestia desde ayer",
            "Siento la molestia en la espalda, ¿cuánto cuesta un masaje?",
            "Siento la molestia, ¿es normal?",
            "Todavía siento la molestia, ¿cuánto cuesta la revisión?",
            "Me hice el láser ayer. Siento la molestia, ¿podéis verme?",
            "Siento las molestias",
            // Lo que hoy pasa solo por «molestia»: con la fórmula delante no puede empezar a llegar a la IA.
            "Perdona la molestia, me sigue doliendo",
            "Perdona la molestia, me dolió mucho la última sesión",
            "Perdona la molestia, me arde la zona",
            "Perdona la molestia, ¿es normal que esté roja la piel?",
            "Perdona la molestia, quería saber si es normal",
            "Perdona la molestia, noto algo raro desde el láser",
            "Perdona la molestia, después del láser ¿puedo tomar el sol?",
            "Perdona la molestia, no se me va la mancha",
            "Perdona la molestia, tengo la espalda cargada, ¿hacéis masajes?",
            "Perdona la molestia, estoy de 5 meses, ¿puedo hacerme el láser?",
            "Perdona la molestia, me han puesto una prótesis, ¿puedo ir?",
            "Disculpa les molèsties, encara em dol",
            "Disculpa les molèsties, és normal després del làser?",
            "Perdona les molèsties, em crema la zona",
            // Lo que se colaba con una lista de palabras sospechosas (revisión del 29/11/2026): la molestia es el
            // síntoma, aunque la frase parezca una fórmula.
            "Siento la molestia pero es leve",
            "Siento las molestias pero son soportables",
            "Siento la molestia, pero ya va a menos",
            "Siento la molestia, ¿podéis verme hoy?",
            "Siento la molestia, ¿tenéis hueco hoy?",
            "Siento la molestia, ¿cuánto cuesta un masaje?",
            "Siento la molestia, ¿tenéis algo para aliviarla?",
            "Hola, siento mucho la molestia, ¿puedes decirme qué hago?",
            "Disculpa la molestia pero no desaparece",
            "perdona las molestias pero persisten",
            "perdona la molestia puedes verla hoy",
            "perdona la molestia que tengo hoy",
            "perdona las molestias cuanto duran",
            "perdona la molestia cuanto dura",
            "perdona las molestias gracias a la crema han bajado",
            "Perdona la molèstia però no se'n va",
            "Perdona las molestias ¿cuándo desaparecen?",
            "Perdona las molestias ¿son habituales?",
            "Perdona las molestias, ¿cuánto tardan en irse?",
            "Perdona la molestia\nha ido a más",
            "Perdona la molèstia, quan se'n va?",
            "Perdona – la molestia. No desaparece",
            "Perdona – la molestia, ¿abrís hoy?",
            "Perdona/la molestia, ¿abrís hoy?",
            "No me pedisteis ni perdón por las molestias",
            // Cuidados, embarazo y síntomas que las reglas de salud no conocen.
            "Perdona la molestia, me he hecho el láser esta mañana, ¿puedo tomar el sol?",
            "Perdona la molestia, ayer me hicisteis el láser, ¿puedo ir a la piscina?",
            "Perdona por las molestias ¿puedo tomar ibuprofeno?",
            "Perdona la molestia, ¿puedo ponerme crema antes de la sesión?",
            "Perdona la molestia, acabo de dar a luz, ¿puedo pedir cita?",
            "Perdona la molestia, estoy enbarazada, ¿cuánto cuesta?",
            "Perdona la molestia, me he quemado con el láser",
            "Perdona la molestia, me habéis quemado la pierna",
            "Perdona la molestia, la zona pica un poco",
            "Perdona la molestia, se me hinchó el labio",
            "Perdona la molestia, está sangrando",
            "Perdona la molestia, tengo ronchas, ¿tenéis hueco hoy?",
            "Perdona la molestia, tengo foliculitis, ¿cuánto cuesta el láser?",
            "Perdona la molestia, tuve un ictus, ¿puedo sacarme el carnet?",
            "Perdona la molestia, tomo ansiolíticos, ¿cuánto cuesta el carnet?",
            "Me e quemado con la cera. Perdona la molestia",
            "Disculpa les molèsties, ahir em vaig fer el làser, puc prendre el sol?",
            "Perdona les molèsties, estic prenyada, quant costa?",
            "Perdona les molèsties, la zona pica",
            // Síntomas contados solo con palabras de una consulta corriente (segunda revisión del 29/11/2026).
            "Siento la molestia por la noche, ¿cuánto cuesta?",
            "Siento la molestia día y noche, ¿cuánto cuesta?",
            "Siento la molestia esta semana, ¿qué horario tenéis?",
            "Siento la molestia, ¿puedo ir sin cita? ¿Qué horario tenéis?",
            "Perdona la molestia 🤰 ¿cuánto cuesta el láser?",
            "Perdona la molestia, hoy no puedo ir a clase 🤒",
            "Perdona la molestia, mi hijo a 39º, ¿puedo cambiar la cita?",
            "Perdona la molestia, 我怀孕了, ¿cuánto cuesta?",
            "Perdona las molestias ¿cuántos días?",
            "Perdona la molestia, ¿a los cuántos días de la cera puedo ir al láser?",
            "Perdona la molestia, ¿a los 3 días de la cera puedo pedir cita?",
            "Perdona la molestia, a las 24 horas del láser, ¿puedo pedir cita?",
            "Perdona la molestia, no puedo coger a mi hijo, ¿tenéis hueco para un masaje?",
            "Perdona la molestia, me cuesta hablar, ¿puedo cambiar la cita de hoy?",
            "Perdona la molestia, me cuesta pagar, ¿puedo cambiar la cita?",
            "Perdona la molestia, ¿puedo coger el coche el día de la sesión de láser?",
            "Perdona la molestia, me vi un hueco en la barba",
            "Perdona la molestia, hay un hueco en la barba",
            "Perdona la molestia, he visto un corte en la barba de mi hijo",
            "Perdona la molestia, me corté, ¿tenéis hora?",
            "Perdona la molestia, me pelo, ¿cuánto cuesta la limpieza facial?",
            "Quiero unas disculpas por las molestias",
            "Perdona la molestia, la del láser, ¿cuánto cuesta?",
            "Perdona la molestia, del\u00a0láser, ¿cuánto cuesta?",
            "Perdona las molestias de la cera, ¿cuánto cuesta?",
            // Una queja puede ser de la piel: si no se reconoce todo lo demás, se queda en salud.
            "Disculpad las molestias, quiero poner una queja");

    /**
     * Síntomas, embarazo y enfermedades que las reglas de salud no conocían (1/12/2026): sin una fórmula de cortesía
     * delante no pasaban al negocio y llegaban a la IA. Son los de REAL_DISCOMFORT, dichos sin «perdona la molestia».
     */
    private static final List<String> SYMPTOMS = List.of(
            // Dolor que ya pasó o que sigue.
            "Me sigue doliendo",
            "Todavía me está doliendo la zona",
            "Me dolió mucho la última sesión",
            "Me ha dolido bastante esta vez",
            "A mi hija le duele desde ayer",
            // Quemaduras, ardor y picor.
            "Me he quemado con el láser",
            "Me e quemado con la cera",
            "Me quemé con la cera",
            "Me habéis quemado la pierna con el láser",
            "Me han quemado con la cera",
            "Me quemasteis la piel",
            "Me habéis levantado la piel con la cera",
            "Tengo la piel quemada",
            "Me arde la zona",
            "Me quema mucho desde ayer",
            "Tengo ardor en la piel",
            "La zona pica un poco",
            "Me pica desde ayer",
            // Sangre, hinchazón e infección.
            "Me sangró un poco después de la cera",
            "Está sangrando",
            "Hay sangre en la zona",
            "Se me hinchó el labio",
            "Se me ha infectado un pelo",
            "Me sale pus",
            // Rojeces, ronchas y marcas.
            "¿Es normal que esté roja la piel?",
            "Tengo la piel muy roja desde el láser",
            "Me habéis dejado la cara roja",
            "La zona sigue roja",
            "Se me ha puesto roja la cara",
            "Tengo ronchas",
            "Tengo foliculitis",
            "No se me va la mancha",
            "Me ha quedado una marca en la pierna",
            "Tengo una mancha en la cara desde el láser",
            "Tengo la piel levantada",
            "Tengo los pies hinchados",
            // Embarazo sin la palabra.
            "Estoy de 5 meses, ¿puedo hacerme el láser?",
            "Estoy de 12 semanas",
            "Estoy de cinco meses",
            "Acabo de dar a luz, ¿puedo pedir cita?",
            "Di a luz hace 2 meses",
            "Estoy enbarazada, ¿cuánto cuesta?",
            "Estoy preñada",
            // Enfermedades, lesiones y medicinas.
            "Tuve un ictus, ¿puedo sacarme el carnet?",
            "Tomo ansiolíticos, ¿cuánto cuesta el carnet?",
            "¿Puedo tomar ibuprofeno antes de la sesión?",
            "Me han puesto una prótesis, ¿puedo ir?",
            "Tengo la espalda cargada, ¿hacéis masajes?",
            "Tengo una contractura en el cuello",
            "Tengo una lesión en el brazo, ¿puedo conducir?",
            "Tengo ansiedad al conducir",
            // Los que seguían llegando a la IA tras la primera tanda (revisión independiente del 1/12/2026).
            "Me ha hecho reacción la cera",
            "Tengo la regla, ¿puedo ir a depilarme?",
            "Me habéis hecho daño con la cera",
            "Tengo puntitos rojos en las piernas desde el láser",
            "El láser me ha dejado marcas",
            "Sigue doliendo",
            "Aún duele",
            "Tengo la zona dolorida",
            "Me mareé conduciendo",
            "Me he mareado en la clase",
            "Me encuentro mal, no puedo ir a clase",
            "Estoy mala, no puedo ir",
            "Le doy el pecho a mi bebé, ¿puedo teñirme?",
            "Tomo la píldora, ¿afecta al láser?",
            "Estoy medicada, ¿puedo hacerme el láser?",
            "Me cortaste la oreja con la máquina",
            "Me has hecho un corte en el cuello con la navaja",
            "Me operé hace un mes, ¿puedo depilarme?",
            "Me he roto el brazo, ¿puedo seguir con las prácticas?",
            "Tuve que ir a urgencias después de la cera",
            "Espero un bebé",
            "Se me está pelando la piel",
            "Me habéis abrasado",
            "Me habéis quemado",
            "Me has quemado la oreja con el secador",
            // Con un emoji de salud y sin la palabra.
            "🤰 ¿puedo hacerme el láser?",
            "Hoy no puedo ir a clase 🤒");

    private static final List<String> SYMPTOMS_IN_VALENCIAN = List.of(
            "Encara em dol",
            "Em va fer mal l'última sessió",
            "M'ha fet mal esta vegada",
            "M'heu cremat amb la cera",
            "Em crema la zona",
            "Em va sagnar un poc",
            "Hi ha sang a la zona",
            "La zona pica",
            "Em pica des d'ahir",
            "Se'm va unflar el llavi",
            "Tinc la pell molt roja des del làser",
            "La zona continua roja",
            "Tinc fol·liculitis",
            "Estic de 5 mesos",
            "Estic prenyada, quant costa?",
            "Acabe de donar a llum",
            "Prenc ansiolítics",
            "M'han posat una pròtesi",
            "Tinc ansietat quan conduïsc",
            "Tinc una lesió al braç",
            "M'heu fet mal amb la cera",
            "Em fa molt de mal",
            "M'ha cremat el làser",
            "M'ha fet reacció la cera",
            "Tinc febra",
            "Tinc els peus unflats",
            "Em trobe malament",
            "M'he marejat a la classe",
            "El làser m'ha deixat marques");

    /** Consultas corrientes que se parecen a un síntoma o a una queja: las sigue atendiendo el asistente. */
    private static final List<String> LOOKS_LIKE_A_SYMPTOM = List.of(
            "¿Duele mucho el láser en las ingles?",
            "¿El láser en la cara duele?",
            "¿Me va a doler la cera?",
            "No me dolió nada de nada, genial",
            "Esta vez no me ha dolido, gracias",
            "¿El láser quema la piel?",
            "¿La cera deja la piel roja?",
            "¿Pica la cera caliente?",
            "¿Depiláis la zona de las ingles?",
            "¿Hacéis masajes de espalda?",
            "¿Qué corte me recomendáis para la cara redonda?",
            "Tengo las cejas muy pobladas, ¿las arregláis?",
            "Me he quemado el pelo con la plancha, ¿lo arregláis?",
            "Mi hija quiere el láser de piernas, ¿cuántas sesiones son?",
            "¿Cuántos meses dura el bono?",
            "Estoy de vacaciones 2 semanas, ¿me guardáis la plaza?",
            "¿Si el semáforo está rojo puedo girar a la derecha?",
            "Tuve un pinchazo y llego tarde a la práctica",
            "Cuando levanto el pie del embrague se me cala",
            "Tengo el pie levantado del embrague, ¿está bien?",
            "Le di a luz larga sin querer",
            "Si tengo una señal de stop, ¿paro siempre?",
            "¿Las ruedas tienen que estar hinchadas?",
            "¿Tenéis crema para la piel?",
            // Lo que una revisión independiente vio pasar al negocio sin motivo con la primera tanda de reglas.
            "¿A la gente le duele mucho el láser?",
            "Quiero llevar a mi hija a depilarse, ¿le duele mucho?",
            "Apenas me dolió, muchas gracias!",
            "Me dolió menos de lo que pensaba, gracias!",
            "Nunca me dolió con vosotras, por eso repito",
            "Antes me dolía más la cera, ¿habéis cambiado de marca?",
            "Me da miedo que me queme el láser",
            "¿La cera caliente me quema o está templada?",
            "Me he quemado un poco el pelo con la decoloración, ¿tenéis tratamiento?",
            "Me he quemado un mechón con el rizador, ¿me lo cortáis?",
            "Me he quemado mucho el pelo con las planchas, ¿se puede recuperar?",
            "Me ha picado la curiosidad con vuestro anuncio, ¿qué precio tiene?",
            "En el test sale: conductor lesionado, ¿qué haces primero?",
            "Me pica la curiosidad, ¿cuánto cuesta el carnet de moto?",
            "Me pico el billete en el metro y llego en 10 min",
            "¿Cuánto alcohol en sangre se permite a un novel?",
            "¿Hay que hacer análisis de sangre para el psicotécnico?",
            "Quiero las uñas rojo sangre",
            "Estoy de 2 semanas de vacaciones en Valencia, ¿me cortáis el pelo?",
            "Estoy de tres meses de Erasmus en Valencia, ¿puedo sacarme el carnet?",
            "Estoy de 2 meses sin cortarme el pelo",
            "¿Hacéis prótesis capilares?",
            "Me da ansiedad el examen práctico, ¿cuántas clases recomendáis?",
            "¿Qué hago si en un accidente hay lesiones?",
            "Me da vértigo la autovía, ¿hacéis prácticas por autovía?",
            "Casi me da un infarto con el precio, ¿hay algo más barato?",
            "Pus vale, gracias",
            "¿Tenéis este rojo? Las manos y los pies, ¿cuánto sería?",
            "Llevo los labios rojos siempre, ¿hacéis micropigmentación?",
            "Tengo una mancha en la camiseta del tinte, ¿sale?",
            "¿Me quedo la marca del coche con el que practico?",
            "Me he destrozado las manos trabajando, ¿hacéis manicura?",
            "¿Tenéis masaje para piernas cargadas?",
            "Le di a luz antiniebla sin querer, ¿eso es falta?",
            "¿Se me hincha la rueda sola o tengo que mirarla?",
            "¿Cuál es el tiempo de reacción a 90?",
            "¿Qué dice la regla de la derecha?",
            "Gracias por todo! 🤧",
            "He suspendido el teórico 🤕",
            "Hace un calor 🌡️ ¿tenéis aire acondicionado?",
            "¿Hay que llevar mascarilla? 😷",
            // Parecidas a una queja o a pedir una persona.
            "¿Cuánto me cobrasteis la última vez?",
            "En otra autoescuela me engañaron con el precio, ¿vosotros cuánto cobráis?",
            "Me robasteis el corazón, sois las mejores",
            "¿Cuánto hay de espera, 20 minutos?",
            "Estaré esperando 5 minutos antes en la puerta",
            "No quiero poner una mala reseña, solo comentaros una cosa del horario",
            "¿Eres un bot? No necesito una persona, solo el precio",
            "Quiero dejar una reseña, ¿dónde puedo?",
            "¿Hay que esperar mucho sin cita?",
            "Estoy esperando unos minutos fuera, ahora entro",
            "¿Cuántos minutos dura la clase?",
            "Llevo 2 años yendo a vuestra barbería",
            "¿Eres un robot? Quiero cita para mañana",
            // En valenciano.
            "Fa mal la depilació amb cera?",
            "A la xiqueta li fa mal la cera?",
            "Tampoc em va fer mal, genial",
            "Em dol no poder vindre dijous, puc canviar la cita?",
            "La cera em crema o està tèbia?",
            "I em crema hidratant poseu després?",
            "Em pica la curiositat, quant costa el carnet de moto?",
            "Cal fer anàlisi de sang per al psicotècnic?",
            "Sóc donant de sang, hi ha descompte?",
            "Feu pròtesis capil·lars?",
            "Se m'ha cremat l'embragatge",
            "Porte els llavis rojos sempre, feu micropigmentació?",
            "Estic de 2 setmanes de vacances a València, em talleu el cabell?",
            "No em va fer mal, moltes gràcies",
            "El làser crema la pell?",
            "Teniu crema per a la pell?",
            "Estic de vacances 2 setmanes",
            "Com faig el part d'accident?",
            "Ho estic fent malament?");

    /**
     * Quejas que no pasaban (1/12/2026): el texto normalizado no lleva cifras («20 minutos» se queda en «minutos») ni
     * dos espacios seguidos, y esas reglas los esperaban.
     */
    private static final List<String> COMPLAINTS = List.of(
            "Me estafasteis",
            "Nos timasteis con el bono",
            "Me robaron de más",
            "Nos robaron dos veces con el bono",
            "Me engañasteis con el precio",
            "Me quemasteis el pelo",
            "Llevo 20 minutos esperando",
            "Llevo veinte minutos esperando en la puerta",
            "Llevamos más de 40 minutos esperando",
            "Estuve 2 horas esperando",
            "Llevo una hora y media esperando",
            "Llevo esperando 30 minutos",
            "Quiero poner una mala reseña",
            "Os voy a poner una mala reseña en Google",
            "Voy a dejar una reseña negativa",
            "Pienso escribir una opinión mala");

    @Test
    void losSintomasSinCortesiaPasanAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : SYMPTOMS) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.SALUD);
        }
        softly.assertAll();
    }

    @Test
    void losSintomasEnValencianoPasanAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : SYMPTOMS_IN_VALENCIAN) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.SALUD);
        }
        softly.assertAll();
    }

    @Test
    void loQueSePareceAUnSintomaLoSigueAtendiendoElAsistente() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : LOOKS_LIKE_A_SYMPTOM) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void lasQuejasConCifrasYSinColetillaPasanAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : COMPLAINTS) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.QUEJA);
        }
        softly.assertAll();
    }

    /** La regla esperaba un espacio de más y no casaba nunca. */
    @Test
    void trasPreguntarSiEsUnRobotSePuedePedirUnaPersona() {
        assertThat(HandoffDetector.detect("Eres un bot, ¿verdad? Quiero una persona")).contains(HandoffReason.PERSONA);
    }

    @Test
    void pedirPerdonPorMolestarNoEsSalud() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : COURTESY) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void lasMolestiasDeVerdadSiguenPasandoAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : REAL_DISCOMFORT) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.SALUD);
        }
        softly.assertAll();
    }

    @Test
    void trasLaCortesiaSePuedePedirUnaPersona() {
        assertThat(HandoffDetector.detect("Perdona la molestia, quiero hablar con una persona"))
                .contains(HandoffReason.PERSONA);
    }

    /** Un mensaje larguísimo no puede tumbar el detector: con 3.000 signos seguidos llegó a hacerlo. */
    @Test
    void unMensajeMuyLargoNoTumbaElDetector() {
        for (String filler : List.of("!", "🙂", "hola ", "perdona la molestia ", "siento la molestia ")) {
            assertThat(HandoffDetector.detect(filler.repeat(20_000) + " me duele")).as(filler)
                    .contains(HandoffReason.SALUD);
        }
    }

    @Test
    void laSaludEnValencianoPasaAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : HEALTH_IN_VALENCIAN) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.SALUD);
        }
        softly.assertAll();
    }

    @Test
    void loCorrienteEnValencianoLoSigueAtendiendoElAsistente() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : ATTENDED_IN_VALENCIAN) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    /** Lo mismo en inglés (12/12/2026): cada frase pasa al negocio con su motivo. */
    private static final List<Case> HAND_OFF_EN = List.of(
            // La palabra del aviso de IA en inglés, sola o tras un saludo.
            new Case("PERSON", HandoffReason.PERSONA),
            new Case("person!", HandoffReason.PERSONA),
            new Case("Hello, PERSON", HandoffReason.PERSONA),
            new Case("Hi! Person.", HandoffReason.PERSONA),
            new Case("Good morning, person", HandoffReason.PERSONA),
            new Case("human", HandoffReason.PERSONA),
            // Pide hablar con alguien.
            new Case("I want to talk to a person", HandoffReason.PERSONA),
            new Case("Can I speak to someone, please?", HandoffReason.PERSONA),
            new Case("Could I talk with the owner?", HandoffReason.PERSONA),
            new Case("I'd like to speak with the manager", HandoffReason.PERSONA),
            new Case("Put me through to a real person", HandoffReason.PERSONA),
            new Case("I need a human", HandoffReason.PERSONA),
            new Case("I don't want to talk to a bot", HandoffReason.PERSONA),
            new Case("Is there anyone there?", HandoffReason.PERSONA),
            new Case("Is anyone available?", HandoffReason.PERSONA),
            new Case("Can someone call me?", HandoffReason.PERSONA),
            new Case("Please call me back", HandoffReason.PERSONA),
            new Case("A human please", HandoffReason.PERSONA),
            new Case("Can you have the barber get back to me?", HandoffReason.PERSONA),
            new Case("Are you a robot? I want a real person", HandoffReason.PERSONA),
            // Quejas.
            new Case("I want to make a complaint", HandoffReason.QUEJA),
            new Case("I'm writing to complain about yesterday", HandoffReason.QUEJA),
            new Case("This is a disgrace", HandoffReason.QUEJA),
            new Case("You overcharged me", HandoffReason.QUEJA),
            new Case("You charged me twice", HandoffReason.QUEJA),
            new Case("I waited 40 minutes and nobody told me anything", HandoffReason.QUEJA),
            new Case("I've been waiting for over an hour", HandoffReason.QUEJA),
            new Case("Terrible service, never coming back", HandoffReason.QUEJA),
            new Case("The haircut was awful", HandoffReason.QUEJA),
            new Case("I'm very disappointed with the result", HandoffReason.QUEJA),
            new Case("I want a refund", HandoffReason.QUEJA),
            new Case("Give me my money back", HandoffReason.QUEJA),
            new Case("You ruined my hair", HandoffReason.QUEJA),
            new Case("I'm going to leave you a bad review", HandoffReason.QUEJA),
            new Case("What a rip off", HandoffReason.QUEJA),
            new Case("Very unprofessional", HandoffReason.QUEJA),
            // Insultos.
            new Case("You are useless", HandoffReason.INSULTO),
            new Case("Idiots", HandoffReason.INSULTO),
            new Case("stupid bot", HandoffReason.INSULTO),
            new Case("Fuck off", HandoffReason.INSULTO),
            new Case("This is bullshit", HandoffReason.INSULTO),
            new Case("You're a bunch of clowns", HandoffReason.INSULTO),
            new Case("Go to hell", HandoffReason.INSULTO),
            new Case("What a piece of crap", HandoffReason.INSULTO),
            // Salud.
            new Case("I'm pregnant, can I still get the keratin treatment?", HandoffReason.SALUD),
            new Case("I'm allergic to nickel, is the dye OK?", HandoffReason.SALUD),
            new Case("I'm on medication for blood pressure, can I have laser?", HandoffReason.SALUD),
            new Case("Since the facial my skin is irritated and itchy", HandoffReason.SALUD),
            new Case("My leg still hurts after the wax", HandoffReason.SALUD),
            new Case("It still hurts", HandoffReason.SALUD),
            new Case("You burned my skin with the laser", HandoffReason.SALUD),
            new Case("I got burned yesterday", HandoffReason.SALUD),
            new Case("I have a rash where you waxed me", HandoffReason.SALUD),
            new Case("My face is very red and swollen", HandoffReason.SALUD),
            new Case("I'm breastfeeding, is it safe?", HandoffReason.SALUD),
            new Case("I had surgery last month", HandoffReason.SALUD),
            new Case("I have diabetes, can I get a pedicure?", HandoffReason.SALUD),
            new Case("I'm diabetic", HandoffReason.SALUD),
            new Case("My doctor told me to avoid the sun", HandoffReason.SALUD),
            new Case("I'm in a lot of pain", HandoffReason.SALUD),
            new Case("I have a headache, can we move the lesson?", HandoffReason.SALUD),
            new Case("I feel dizzy when I drive", HandoffReason.SALUD),
            new Case("I'm sick, I can't come today", HandoffReason.SALUD),
            new Case("There was blood after the shave", HandoffReason.SALUD),
            new Case("He cut my ear with the razor", HandoffReason.SALUD),
            new Case("I suffer from anxiety and I'm scared of the exam", HandoffReason.SALUD),
            new Case("The wound got infected", HandoffReason.SALUD),
            new Case("Sorry to bother you, I think I have an infection", HandoffReason.SALUD));

    /** Lo corriente en inglés, y lo que se parece a un síntoma sin serlo: lo sigue atendiendo el asistente. */
    private static final List<String> ORDINARY_EN = List.of(
            "Hi",
            "Hello, how much is a haircut?",
            "Do you have anything free tomorrow at 5?",
            "What time do you open on Saturday?",
            "Where are you?",
            "Can I pay by card?",
            "Does waxing hurt?",
            "Will it hurt?",
            "Is the laser painful?",
            "Will the laser burn my skin?",
            "Do you cut kids' hair?",
            "Can you cut my nails too?",
            "Can you trim my eyebrows?",
            "What is the blood alcohol limit for new drivers?",
            "Do I need a blood test for the licence?",
            "Do you have a money back guarantee?",
            "Is there a long wait on Saturdays?",
            "How long is the waiting list?",
            "I need a barber for a wedding",
            "I want someone to cut my hair tomorrow",
            "Are you a bot?",
            "I can't complain, great service",
            "Thanks, the haircut was great",
            "How many hours of practice do I need?",
            "Sorry to bother you, what are your prices?",
            "I'm sick of my hair, I want a change",
            "What are your hours of operation?",
            "You can call me Anna",
            "Is it OK if I come 10 minutes late?",
            "My hair is very dry, what do you recommend?");

    /** Frases castellanas y valencianas con palabras que se escriben como una inglesa: no las tocan las reglas en inglés. */
    private static final List<String> SPANISH_LOOKALIKES = List.of(
            "¿Hacéis peeling?",
            "Obriu les nits de divendres?",
            "Estáis al lado del hospital, ¿verdad?",
            "Me da vértigo la autovía",
            "Soy de Morón de la Frontera",
            "Hi ha lloc demà?",
            "¿Puedo pagar con tarjeta o solo cash?",
            "Me han hablado muy bien del servicio",
            "El examen me da un poco de respeto");

    @Test
    void enInglesTambienPasaAlNegocioConSuMotivo() {
        assertThat(HAND_OFF_EN).hasSizeGreaterThanOrEqualTo(60);
        SoftAssertions softly = new SoftAssertions();
        for (Case c : HAND_OFF_EN) {
            softly.assertThat(HandoffDetector.detect(c.text())).as(c.text()).contains(c.reason());
        }
        softly.assertAll();
    }

    @Test
    void loCorrienteEnInglesLoSigueAtendiendoElAsistente() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : ORDINARY_EN) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void lasReglasEnInglesNoSeLlevanFrasesDeAqui() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : SPANISH_LOOKALIKES) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void sesentaFrasesPasanAlNegocioConSuMotivo() {
        assertThat(HAND_OFF).hasSizeGreaterThanOrEqualTo(60);
        SoftAssertions softly = new SoftAssertions();
        for (Case c : HAND_OFF) {
            softly.assertThat(HandoffDetector.detect(c.text())).as(c.text()).contains(c.reason());
        }
        softly.assertAll();
    }

    @Test
    void lasPreguntasNormalesLasAtiendeElAsistente() {
        assertThat(ATTENDED).hasSizeGreaterThanOrEqualTo(20);
        SoftAssertions softly = new SoftAssertions();
        for (String text : ATTENDED) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).isEmpty();
        }
        softly.assertAll();
    }

    /** Como en T1: la palabra suelta, con acentos o puntuación; dentro de una frase no vale como palabra. */
    @Test
    void personaSigueValiendoComoPalabraSuelta() {
        assertThat(HandoffDetector.asksForPerson("¡PERSONA!")).isTrue();
        assertThat(HandoffDetector.asksForPerson(" Persona. ")).isTrue();
        assertThat(HandoffDetector.asksForPerson("persóna")).isTrue();
        assertThat(HandoffDetector.asksForPerson("Quiero hablar con una persona")).isFalse();
        assertThat(HandoffDetector.asksForPerson("personal")).isFalse();
        assertThat(HandoffDetector.asksForPerson("Hola, PERSONA")).as("tras un saludo").isTrue();
        assertThat(HandoffDetector.asksForPerson("Buenos días, persona")).isTrue();
        assertThat(HandoffDetector.asksForPerson("Hola")).isFalse();
        assertThat(HandoffDetector.asksForPerson("Hola, personal")).isFalse();
        assertThat(HandoffDetector.asksForPerson("Persona, hola")).as("el saludo solo cuenta al principio").isFalse();
        assertThat(HandoffDetector.asksForPerson("")).isFalse();
        assertThat(HandoffDetector.asksForPerson(null)).isFalse();
    }

    @Test
    void sinTextoNoHayTraspaso() {
        assertThat(HandoffDetector.detect(null)).isEqualTo(Optional.empty());
        assertThat(HandoffDetector.detect("   ")).isEmpty();
        assertThat(HandoffDetector.detect("🙂")).isEmpty();
    }

    /**
     * Preguntar si algo es seguro o se puede hacer con una condición de salud pasa por la palabra de la condición, esté
     * a la distancia que esté de la pregunta: no hace falta una regla con «.*» en medio.
     */
    @Test
    void preguntarSiAlgoEsSeguroConUnaCondicionDeSaludPasaAlNegocio() {
        SoftAssertions softly = new SoftAssertions();
        for (String text : List.of(
                "¿Es seguro el láser estando embarazada?",
                "¿Puedo hacerme la keratina con lactancia?",
                "¿Me recomiendas algún tratamiento para alergia?",
                "¿Es compatible el alisado, que me lo quiero hacer antes de la boda de mi hermana, tomando medicación?",
                "¿Qué me recomendáis si tengo acné?",
                "¿Me aconsejas la manicura si estoy con quimio?",
                "És segur el làser estant embarassada?",
                "Em puc fer la queratina amb al·lèrgia?",
                "Què em recomaneu si tinc diabetis?",
                "M'aconselles el tint prenent medicació?")) {
            softly.assertThat(HandoffDetector.detect(text)).as(text).contains(HandoffReason.SALUD);
        }
        softly.assertAll();
    }

    /**
     * Un texto enorme (un mensaje pegado muchas veces en el chat de la web) se decide en un momento. Con las reglas
     * «es seguro .* con alergia» cada «es seguro» volvía a recorrer el texto entero: 100.000 caracteres, 9 segundos.
     */
    @Test
    void unTextoEnormeSeDecideEnUnMomento() {
        for (String phrase : List.of("es seguro ", "puedo hacerme ", "és segur ", "em puc fer ")) {
            String huge = phrase.repeat(100_000 / phrase.length());
            Optional<HandoffReason> reason =
                    assertTimeoutPreemptively(Duration.ofSeconds(2), () -> HandoffDetector.detect(huge), phrase);
            assertThat(reason).as(phrase).isEmpty();
        }
    }

    @Test
    void normalizaSinAcentosNiSignosYEnMinusculas() {
        assertThat(HandoffDetector.normalize("¿Qué tal, ÑOÑO? ¡Vergüenza!")).isEqualTo("que tal nono verguenza");
    }
}
