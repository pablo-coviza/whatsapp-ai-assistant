# Observability

Everything here is derived from one source: JSON events written by the application. Metrics, alerts and
dashboards are defined as code on top of them, and tests tie the three together.

```
application ──▶ logger "asistente.eventos" ──▶ log sink ──▶ bucket "eventos" (400 days, Log Analytics)
   one JSON line per fact                                        │
                                                                 ├─▶ 28 log-based metrics ─▶ 14 alerts
                                                                 │                         └▶ 3 dashboards
                                                                 └─▶ linked BigQuery dataset (SQL per business)
```

## Events

`JsonLineTelemetry` writes one line per fact. The schemas in `src/main/resources/eventos` are the source
of truth: 18 event types, 42 versioned files.

| Event | What it records |
| --- | --- |
| `webhook`, `mensaje_recibido` | A webhook call and each inbound message |
| `atencion` | The outcome of handling one message: answered, by which link, why not |
| `ia_intento` | One model call: provider, model, link, attempt, result, latency, tokens, cost |
| `circuito` | A circuit breaker changing state |
| `cuota` | A quota or budget threshold being crossed |
| `whatsapp_envio`, `whatsapp_estado` | A send to the Cloud API and Meta's delivery status |
| `pausa_negocio`, `whatsapp_cuenta` | The business replying by hand; Meta's notices about the account |
| `aviso_negocio` | A notice to the business by email |
| `transcripcion`, `medio_fallido` | Voice note transcription and media that failed |
| `chat_web`, `cita`, `recordatorio`, `panel`, `alta` | Web chat, booking, reminders, panel, onboarding |

An `ia_intento` line, shortened:

```json
{"evento":"ia_intento","schema_version":1,"ts":"2026-10-16T09:15:02.481Z","entorno":"prd",
 "negocio":"barberia-centro","ref_mensaje":"v1:Hn3kQ8wZpL2xY7vB0cR5tA","proveedor":"claude-vertex",
 "eslabon":1,"intento":1,"resultado":"ok","latencia_ms":1830,
 "tokens":{"entrada":1200,"cache_lectura":3000,"cache_escritura":0,"salida":95,"razonamiento":0},
 "coste_usd_micros":217.25}
```

Rules, all enforced by `EventSchemasTest`:

1. **No free text, no phone numbers.** Every string field is an enum, a constant or a pattern. The
   contact is a pseudonym and the message is a keyed hash of its id.
2. **Every field is always present.** What does not apply is `null`, never omitted, so columns are
   stable and a missing field is an error.
3. **No extra fields** (`additionalProperties: false`).
4. **A published schema never changes.** Each file's SHA-256 is pinned in `huellas.sha256`; a change
   means a new version (`atencion` is at v10).
5. Examples must validate, and examples carrying personal data must not.

`PrivacyLogTest` also validates every line emitted during an end-to-end run against its schema.

## Storage

Defined in `infra/modulos/observabilidad/main.tf`:

- A dedicated log bucket for events, in `europe-west1`, 400 days, with Log Analytics and a linked
  BigQuery dataset. Each event is stored once: the default sink excludes them.
- Application logs go to a second bucket with 30 days.
- Browser requests to the web chat and the onboarding page are excluded from request logs, so the
  visitor's IP is not stored.

## Metrics

`metricas.json` is the catalog: 28 log-based metrics, each one naming the event it reads and its labels.
Terraform creates them from that file.

- Counters: webhook results, handling outcome and reason, model calls by provider and result, link that
  answered, circuit openings, sends and delivery states, quotas, notices.
- Distributions: handling latency, model latency by provider, send latency, webhook delay.
- Cost and tokens: model cost by provider; input, cache read, cache write, output and reasoning tokens.

`LogMetricsCatalogTest` checks that every metric reads an event and fields that exist, that labels come
only from closed lists (never business, contact or references), and that the worst-case volume fits the
monthly budget written in the catalog.

Per-business and per-contact questions are answered with SQL over the events, not with metric labels.
That keeps cardinality bounded and identifiers out of Monitoring.

## Alerts

14 policies in `alertas.tf`:

| Policy | Fires when |
| --- | --- |
| `ia_caida` | Fixed replies are being sent because no model answers |
| `mensajes_sin_atender` | A handling error or a send not accepted, in 10 minutes |
| `respaldo` | More than 2 % of answers come from a link that is not the first, over 6 hours |
| `atencion_lenta` | p95 handling latency above 10 s in an hour, with at least 30 messages |
| `circuito` | A circuit opens on a dependency |
| `presupuesto` | A business crosses 80 %, 100 % or the hard stop |
| `firmas_invalidas` | A spike of webhook calls with no valid signature |
| `whatsapp_fallidos`, `whatsapp_131047` | Failed deliveries above 5 %; a send outside the 24 h window |
| `avisos_sin_entregar` | A notice email to a business did not go out |
| `voz_fallida`, `voz_web_fallida`, `voz_coste_sin_sumar` | WhatsApp voice notes failing; web chat microphone audios failing, measured apart; voice cost not added to the monthly spend |
| `monitoring_bytes` | The metrics themselves exceed 2 MiB in 24 hours |

Ratio alerts carry a minimum-volume condition, so three messages at night do not page anyone.

## Dashboards

Three dashboards as JSON in `paneles/`: now (13 widgets), usage and cost (8), model calls (6).

## Tests

A filter with a misspelled label is accepted by Terraform and by the API, and the alert never fires.
Some of these alerts cannot be exercised in staging without causing the failure. So the definitions are
checked statically, in `mvn verify`:

- `AlertsTest`: every label filtered or grouped belongs to that metric, and every value compared is in
  the closed list of the event field.
- `DashboardsTest`: every field exists in the Monitoring API's Dashboard schema, every metric read is in
  the catalog, and nothing groups by business or contact.
- `terraform test` in the module, with a mocked provider: buckets in the region, each event stored
  once, metrics created from the catalog, dashboards and alerts present.
