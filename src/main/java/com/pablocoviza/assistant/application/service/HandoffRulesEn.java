package com.pablocoviza.assistant.application.service;

import static com.pablocoviza.assistant.application.service.HandoffDetector.words;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Las reglas de traspaso en inglés (12/12/2026): las mismas cuatro que HandoffDetector tiene en castellano y en
 * valenciano, para que un mensaje en inglés que pide una persona, se queja, insulta o habla de salud pase al negocio
 * igual, sin que lo vea la IA. Se miran sobre el mismo texto normalizado (sin acentos, en minúsculas y solo letras: el
 * apóstrofo es un espacio, «don't» llega como «don t» e «I'm», como «i m») y con todos los mensajes, también los
 * castellanos. Por eso no hay aquí ninguna palabra que se escriba en castellano o en valenciano con otro sentido:
 * «peeling» es un servicio, «nits» son las noches, «hospital» es una dirección, «vértigo» solo cuenta con quien lo
 * tiene y Morón es un pueblo. Las que se escriben igual y ya son salud (acne, herpes, cancer, diabetes…) están en
 * HandoffDetector.
 *
 * <p>Como allí, las de salud son frases concretas y no lo cubren todo: antes de añadir una, se pone en la tabla de
 * HandoffDetectorTest junto a las preguntas corrientes que se le parecen («does waxing hurt?», «blood alcohol
 * limit»), que tienen que seguir llegando al asistente.
 */
final class HandoffRulesEn {

    /** Con quién se puede pedir hablar. */
    private static final String SOMEONE = "(someone|somebody|anyone|anybody|a person|a human|a human being|a real person"
            + "|a real human|an actual person|an actual human|a live person|a live agent|an agent|a representative"
            + "|a rep|an operator|a member of staff|a staff member|the staff|the owner|the manager|a manager|the boss"
            + "|the barber|a barber|the hairdresser|a hairdresser|the stylist|a stylist|the instructor|an instructor"
            + "|customer service|customer support)";
    /** Lo que se puede querer o pedir sin más: «I need a barber» no pide hablar con nadie. */
    private static final String HUMAN = "(a person|a human|a human being|a real person|a real human|an actual person"
            + "|an actual human|a live person|a live agent|an agent|a representative|an operator)";
    private static final String BOT = "(a bot|a robot|a machine|a chatbot|an ai|the bot|the ai|this bot|bots|robots"
            + "|machines)";
    private static final String REACH = "(call|phone|ring|contact|write to|message|text|reply to|answer|get back to)";

    static final List<Pattern> PERSON = List.of(
            words("(talk|speak|chat|talking|speaking) (to|with) " + SOMEONE),
            words("(put me through to|connect me (to|with)|transfer me to|pass me (on |over )?to|get me) " + SOMEONE),
            words("(i want|i need|i d like|i would like|i prefer|i d prefer|i would prefer|can i have|could i have"
                    + "|can i get|could i get|give me) " + HUMAN),
            words("(have|get|let|ask|tell) " + SOMEONE + " (to )?" + REACH + " me"),
            words("(can|could|will|would) " + SOMEONE + " (please )?" + REACH + " me"),
            words("is (there )?(anyone|anybody|someone|somebody|a person|a human|a real person)"
                    + " (there|here|around|available|real)"),
            words("(don t|do not|dont) want (to (talk|speak|chat) (to|with) )?" + BOT),
            words("(a |an )?(human|person|agent|real person) please"),
            words("(can you|could you|can someone|could someone|please|pls) (call|phone|ring) me"),
            words("(call|phone|ring) me (back|please|pls|when|as soon|asap|now|today|tomorrow|later)"),
            words("give me a (call|ring)"));

    private static final String AWFUL = "(terrible|awful|horrible|appalling|unacceptable|disgraceful|dreadful|shocking"
            + "|worst|rude|disgusting)";
    private static final String THE_JOB = "(service|experience|haircut|cut|job|treatment|attitude|result)";

    static final List<Pattern> COMPLAINT = List.of(
            words("(make|file|lodge|submit|raise|have|put in) (a|an|my) (formal |official )?complaint"),
            // «I can't complain» es de quien está contento.
            words("(?<! t )(?<! not )(?<! cannot )(complain|complaining)"),
            words("(complaint form|complaints book|complaints procedure|formal complaint|official complaint)"),
            // «Do you have a money back guarantee?» es una pregunta de antes de venir.
            words("(i want|i need|i demand|i expect|we want|give me|want) (a |my |a full |full )?(refund|money back)"),
            words("(refund me|(give|want|need) (me )?my money back)"),
            words("(this is|that is|that s|it is|it s|what) (a|an) (scam|rip off|ripoff|disgrace|joke|shame|outrage"
                    + "|robbery|fraud|con)"),
            words("(what a|such a|total|complete|absolute) (scam|rip off|ripoff|disgrace|joke|shame|mess|disaster)"),
            words("(ripped me off|scammed me|conned me|cheated me|overcharged"
                    + "|charged me (twice|double|too much|more|extra)|double charged)"),
            words(AWFUL + " (customer )?" + THE_JOB),
            words("poor (customer )?service"),
            words(THE_JOB + " (was|is|were) (so |really |absolutely )?(terrible|awful|horrible|appalling|unacceptable"
                    + "|disgraceful|dreadful|shocking|a disaster|a mess|a joke|rubbish|the worst)"),
            words("(i am|i m|im|we are|we re|i feel|i was|we were) (very |really |so |extremely |quite |pretty |totally )?"
                    + "(unhappy|disappointed|upset|angry|furious|dissatisfied|fed up|annoyed|disgusted|not happy"
                    + "|not satisfied)"),
            words("(never coming back|not coming back|never going back|never again|won t be back|will not be back"
                    + "|wont be back|won t be coming back|last time i come)"),
            words("(you|they|he|she|the barber|the stylist) (ruined|destroyed|wrecked|botched|messed up|damaged) my"),
            words("(stood me up|left me waiting|kept me waiting|no one showed up|nobody showed up|nobody came|no one came)"),
            // Las cifras se pierden al normalizar: «waited 40 minutes» llega como «waited minutes».
            words("(waiting|waited) (for )?(over |more than |almost |nearly |about )?(an hour|one hour|two hours"
                    + "|half an hour|ages|forever|minutes|hours|[a-z]+ (minutes|hours))"),
            words("(leave|leaving|write|writing|post|posting|give|giving) (you )?(a |an )?(bad|negative|terrible|awful"
                    + "|one star) review"),
            words("(report you|sue you|my lawyer|my solicitor|trading standards|consumer protection|consumer affairs)"),
            words("unprofessional"));

    static final List<Pattern> INSULT = List.of(
            words("(idiot|idiots|asshole|assholes|arsehole|arseholes|bastard|bastards|bitch|bitches|dickhead|dickheads"
                    + "|prick|pricks|wanker|wankers|twat|twats|cunt|cunts|jerk|jerks|scumbag|scumbags|motherfucker"
                    + "|motherfuckers|fucker|fuckers|fuck|fucking|fucked|shit|shitty|bullshit|crap|crappy|bollocks"
                    + "|dumbass|thieves|scammer|scammers|crooks|liars)"),
            words("(you are|you re|youre|you|bunch of|what a) (so |such |a |an |all |really |fucking |total |complete )*"
                    + "(stupid|useless|dumb|pathetic|incompetent|thief|liar|loser|losers|clown|clowns|joke|disgrace"
                    + "|garbage|trash|rubbish|worthless|idiotic|ridiculous)"),
            words("(stupid|useless|dumb|damn|bloody|worthless) (bot|robot|machine|ai|assistant|chatbot|thing|app|people"
                    + "|service|company)"),
            words("(screw you|piss off|go to hell|shut up|you suck|this sucks|get lost|son of a bitch|sons of bitches"
                    + "|piece of (shit|crap|garbage|trash)|kiss my ass|eat shit|up yours)"));

    // Como en castellano: partes del cuerpo para que una rojez, una quemadura o un corte sean del cuerpo. Sin el pelo
    // ni las uñas: «you burned my hair» es una queja y «cut my nails», un servicio.
    private static final String BODY = "(?:skin|face|scalp|head|neck|back|leg|legs|arm|arms|armpit|armpits|underarm"
            + "|underarms|bikini line|lip|lips|eye|eyes|eyelid|eyelids|eyebrow|eyebrows|hand|hands|foot|feet|chest"
            + "|stomach|belly|thigh|thighs|knee|knees|ear|ears|cheek|cheeks|chin|finger|fingers|shoulder|shoulders"
            + "|ankle|ankles|nose|forehead|wrist|wrists|toe|toes|throat|hip|hips|elbow|elbows)";
    private static final String MY = "(?:my|his|her|the|both|my whole|my entire)";
    private static final String A_LOT = "(?:a |an |some |bad |terrible |severe |sharp |constant |chronic |a lot of |so much )*";

    static final List<Pattern> HEALTH = List.of(
            words("(pregnant|pregnancy|breastfeeding|breast feeding|postpartum|post partum|c section|caesarean|cesarean"
                    + "|miscarriage|gave birth|giving birth|having a baby|expecting a baby|on my period|menstruation)"),
            words("(allergy|allergies|allergic|hives|anaphylaxis)"),
            words("(medication|medications|meds|antibiotic|antibiotics|blood thinner|blood thinners|anticoagulant"
                    + "|anticoagulants|antidepressant|antidepressants|isotretinoin|accutane|roaccutane|steroid|steroids"
                    + "|cortisone|chemo|chemotherapy|radiotherapy|medical treatment|hormone treatment|hormonal treatment"
                    + "|prescription|prescribed|my doctor|my gp|my dermatologist|my physician"
                    + "|the doctor (said|told|says|prescribed|recommended)|doctor s (orders|note)|ibuprofen|paracetamol"
                    + "|painkiller|painkillers|antihistamine|antihistamines|insulin|birth control|the pill)"),
            words("(rash|rashes|blister|blisters|itchy|itching|itches|swollen|swelling|inflamed|inflammation|infected"
                    + "|infection|infections|bleeding|bleeds|bled|wound|wounds|sore|sores|bruise|bruises|bruised|scab"
                    + "|scabs|stinging|stings|burning sensation|redness|irritated|irritation|bumps|pimples"
                    + "|a scar|scars|scarring|dark spots)"),
            // Solo lo que no se escribe igual en castellano: lo demás ya está en HandoffDetector.
            words("(fungus|fungal|wart|warts|tumour|diabetic|epilepsy|epileptic|pacemaker|high blood pressure"
                    + "|hypertension|anaemia|thyroid|asthma|hiv|varicose|thrombosis|disease|diseases|illness"
                    + "|medical condition|skin condition|heart condition|health condition|health issue|health issues"
                    + "|health problem|health problems|surgery|recent operation|had an operation|my operation|operated on"
                    + "|fever|flu|contagious|lice|scabies|hair loss|losing my hair|my hair is falling out|concussion"
                    + "|seizure|seizures|a stroke|heart attack|migraine|migraines|panic attack|panic attacks"
                    + "|anxiety attack|anxiety attacks|depression|sprain|sprained|fracture|fractured|sciatica|tendonitis"
                    + "|injury|injuries|injured)"),
            // Dolor que ya pasó o que sigue, de quien lo tiene. «Does waxing hurt?», «will it hurt?» y «is the laser
            // painful?» son de antes de venir y siguen llegando al asistente.
            words("(?:(?:still|really) hurts|" + MY + " " + BODY + " (?:hurts|hurt|aches|ache|is hurting|are hurting"
                    + "|is killing me|are killing me)|hurts (?:a lot|so much|so bad|like hell|when i)"
                    + "|(?:you|they|he|she|it) hurt me|hurt myself|(?:been|was|is|am|are) hurting)"),
            words("(?:i am|i m|im|i ve been|i have been|i was|she is|he is|she s|he s|still) in"
                    + " (?:a lot of |so much |severe |terrible |constant )?pain"),
            words("(?:have|having|had|got|get|getting|feel|feeling|felt) " + A_LOT + "(?:pain|pains|ache|aches|headache"
                    + "|headaches|backache|toothache|stomach ache|cramps)"),
            words("(?:(?:back|neck|chest|stomach|knee|shoulder|tooth|joint|muscle|nerve|chronic|severe|sharp|constant)"
                    + " pain|pain in " + MY + ")"),
            // Quemaduras y cortes, con la parte del cuerpo o con quien los tiene: «will the laser burn?» no.
            words("(?:burned|burnt|scalded) " + MY + " " + BODY),
            words("(?:cut|nicked) " + MY + " (?!(?:eyebrow|eyebrows|head|neck|back) )" + BODY),
            words("(?:(?:got|been|was|were|am|m|is) (?:badly |really )?(?:burned|burnt)|(?:you|they|he|she|it)"
                    + " (?:burned|burnt) me|(?:a|the|my|bad|nasty) burn|burn marks|burns on)"),
            // «Blood alcohol limit» y «blood test» son de la teórica y del psicotécnico.
            words("blood(?! (?:alcohol|test|tests|type|donor|donation) )"),
            words(MY + " " + BODY + " (?:is|are|was|were|got|went|has gone|have gone|looks|look|feels|feel|turned"
                    + "|has been|have been) (?:very |really |so |all |still |a bit |quite |bright )?(?:red|purple|swollen"
                    + "|burned|burnt|raw|sore|itchy|numb|bleeding|infected|inflamed|irritated|bruised|peeling|blistered"
                    + "|covered in (?:spots|bumps|pimples|a rash))"),
            // «I'm sick of waiting» es una queja, no un síntoma.
            words("(?:feel|feeling|felt|am|m|im|was|got|get|getting) (?:very |really |so |a bit |quite )?(?:sick|ill"
                    + "|unwell|dizzy|faint|nauseous|lightheaded|light headed)(?! of )"),
            words("(?:dizziness|fainted|passed out|threw up|throwing up|vomiting|vomited|nauseous)"),
            // Las que también se dicen de los nervios, solo con quien las tiene, como en castellano.
            words("(?:i have|i ve got|i got|i suffer from|suffering from|diagnosed with|i get) (?:bad |severe )?"
                    + "(?:anxiety|vertigo)"));

    private HandoffRulesEn() {
    }
}
