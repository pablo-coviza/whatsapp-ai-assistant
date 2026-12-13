# WhatsApp AI assistant

[![CI](https://github.com/pablo-coviza/whatsapp-ai-assistant/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/pablo-coviza/whatsapp-ai-assistant/actions/workflows/ci.yml)

An LLM-backed assistant that answers the WhatsApp of small appointment-based businesses (barbershops,
beauty salons): prices, opening hours, how to book. It receives Meta's webhook, applies per-business and
per-contact quotas, asks a chain of models with fallbacks, and replies through the WhatsApp Cloud API.

Spring Boot 4.1, Java 21, hexagonal architecture, Firestore, Terraform on Google Cloud.

## Status

This is a public copy of a private repository, published as a work sample.

- **It is live.** The chat on [pablocoviza.com](https://pablocoviza.com) runs on this code, with the
  quotas, model chain, cost accounting and telemetry described below, and stays there as a running
  showcase. Its prompt is in Spanish and tells it to answer in the visitor's language.
- The WhatsApp side is live as well, on a demo number for a demo barbershop.
- The code, the tests and the Terraform are the real ones. What was left out is listed in
  [What was removed](#what-was-removed).
- **Code comments, event names and test names are in Spanish**, as in the original. This README and
  `docs/` are in English.

## How a message is handled

```
Meta webhook ──▶ driving/whatsapp ──▶ application ──────────▶ driven/ai        Vertex AI, Bedrock
                 signature check      quotas and budget       driven/whatsapp  Cloud API (send)
                 fast 200             model chain             driven/firestore counters, dedupe, pauses
                 dedupe               cost accounting         driven/email     notices to the business
                                      hand-off to a person    driven/telemetry JSON events
```

Packages under `com.pablocoviza.assistant`: `domain`, `application` (ports and services), `driving`
(inbound adapters), `driven` (outbound adapters), `infrastructure` (wiring and config).

1. The webhook validates `X-Hub-Signature-256` with the app secret. No header or a bad signature is a 401
   before the body is parsed; bodies over 4 MiB are a 413.
2. It answers 200 right away and handles the message on a virtual thread, so Meta does not retry.
3. Each message is processed once. Meta resends webhooks for up to 7 days, so a keyed hash of the message
   id is remembered for 8 days.
4. A message older than 23 h 50 min is not answered: WhatsApp does not allow replies after 24 h. The
   business is notified instead.
5. Quotas and budget are checked (see [Quotas and cost](#quotas-and-cost)).
6. The model chain produces the reply (see [Reliability](#reliability)).
7. Usage is recorded with a single write per reply: replies this month and AI cost.
8. If the business answers a contact by hand from its own WhatsApp Business app, the assistant stays
   silent with that contact for 12 hours (configurable per business).

The same core also serves a web chat with its own limits (`/web/chat`), transcribes incoming voice
notes (Chirp 3 on Speech-to-Text, answered in writing), onboards a business with Meta Embedded Signup,
gives the business a small panel, and books, changes and cancels appointments behind a calendar port.
The calendar adapter today is Firestore-backed and is the one the demo business uses.

## Languages and voice

Business profiles are written in Spanish and say "answer in Spanish". English was added on top without
touching them.

- **English on WhatsApp.** `ReplyLanguage` decides per message, from word lists, whether the contact
  writes in English. With no signal in the message (a "ok", a number) it looks at the contact's earlier
  messages, and defaults to Spanish.
- **The Spanish prompt does not change.** For an English message one language rule is appended after
  the fixed rules (`ConversationPrompt.ENGLISH`). A Spanish message sends the model exactly what it
  sent before.
- **Fixed texts and hand-off in English.** Replies that do not come from the model (AI notice, apologies,
  voice note limits, hand-off to a person) have English versions in `EnglishTexts`, and `HandoffRulesEn` detects
  a request for a person, a complaint, an insult or a health question written in English.
- **Booking is still Spanish only.** In English the assistant says so and offers a person. It never
  claims an appointment was booked.
- **Voice notes in two languages per request.** Speech-to-Text answered 400 to a request with three
  language codes, so `ChirpSettings` refuses to start with more than two. Notes are heard as Spanish and
  English. A contact who has been writing in Valencian is heard as Valencian and Spanish instead, and
  the model is told to answer that note in Valencian even when the transcript comes back in
  Spanish.
- **Microphone on the web chat.** `POST /web/chat-audio` transcribes a recording of up to 30 seconds,
  in Spanish or English, and returns the text for the visitor to send. It does not answer. It has its
  own caps: 5 recordings per conversation, 10 per IP and 100 in total per day, and 1 € of transcription
  per month.

The English and Valencian rules were checked by hand on the demo number, by text and by voice note.
They have not been measured with an eval set, and the language pairs have not been run against a
labelled audio set.

## Reliability

`AiProviderChain` tries providers in order and returns the first good answer.

| Order | Provider | Covers |
| --- | --- | --- |
| 1 | Claude Haiku 5.5 on Vertex AI, EU | The normal reply |
| 2 | Gemini 3.1 Flash-Lite on Vertex AI, EU | Claude failing or out of capacity on Google |
| 3 | Claude Haiku 4.5 on Amazon Bedrock, EU | A Google Cloud outage. Off by default, switched on per environment |
| 4 | A fixed reply from the business profile | Every provider failing (the business is notified) |

- **Retries are decided in one place.** The first provider is retried once; the others get one attempt.
  The SDKs are configured not to retry on their own.
- **One circuit breaker per provider** (Resilience4j). After 3 consecutive failures the provider is
  skipped for 5 minutes instead of waiting for its timeout again.
- **Only provider-health failures open a circuit**: timeout, rate limit, server error, unclassified
  error. A refusal or an empty answer depends on one contact's text, so it does not open the circuit
  (otherwise one contact could switch the model off for everyone). A refusal is not retried on the same
  provider; the chain moves on.
- **Deadlines.** Each call waits 8 s at most. The whole chain has a budget: 25 s on WhatsApp, 9 s on the
  web chat. The first call is always made; later attempts start only if they still fit.
- Claude runs without extended thinking and at low effort: for price and schedule questions it adds
  latency and cost, not quality.

The Bedrock link authenticates with no long-lived AWS keys: the Cloud Run service account presents its
Google identity token to AWS STS. The role is in `infra/aws/bedrock`, and the link is enabled with one
Terraform variable once the AWS account has quota for the model.

## Quotas and cost

Order of priorities in every decision: per-customer quotas, then security, then resilience, then cost.

- **Per contact:** more than 30 messages in a day are not answered, and the business is notified.
- **Per business:** a monthly variable budget (10 € by default). When it is spent, replies get shorter.
  At 200 % there is a hard stop: a fixed reply with no model call until the first of the month.
  The operator is notified at 80 % and 100 %.
- **Cost** counts input, cache read, cache write, output and reasoning tokens, at the price of the
  region actually used, converted with a configured exchange rate (`assistant.pricing`).
- Counters live in Firestore, so quotas hold across instances. A contract test suite, with concurrency,
  runs against both the in-memory and the Firestore implementations.
- The web chat has its own caps per IP and per day. `WebChatSpendTest` checks that, at default limits,
  the most a public web chat can spend in a month stays under a third of the business budget.

## Privacy

- No message text, phone number or WhatsApp message id is ever logged, and neither are exception
  messages (they can carry an HTTP response body): only exception classes. `PrivacyLogTest` drives every
  path, error paths included, and fails if the log contains any of them or nine digits in a row.
- A contact is identified by a pseudonym: HMAC(business key, phone + per-contact salt). Deleting the
  salt unlinks that person; destroying the business key unlinks the whole business.
- Firestore holds no phone numbers or message ids, in document ids or in fields
  (`WhatsAppWebhookFirestoreIntegrationTest`).
- Data is processed in the EU (Vertex AI `eu` / `europe-west1`, Bedrock `eu-west-1`).

## Observability

Telemetry is one JSON line per fact, written to a dedicated logger and routed by a log sink to its own
bucket. Metrics, alerts and dashboards are derived from those lines and defined as code in
`infra/modulos/observabilidad`. Details in [docs/observability.md](docs/observability.md).

- **Events:** 18 event types, 42 versioned JSON Schemas in `src/main/resources/eventos`. No free-text
  fields, every field always present, no extra fields. A published schema never changes: its SHA-256 is
  pinned, and a change means a new version.
- **Metrics:** 28 log-based metrics declared in one catalog (`metricas.json`). Labels only come from
  closed lists, never business or contact ids.
- **Alerts:** 14 alert policies (model chain down, messages left unanswered, fallback share above 2 %,
  p95 latency, circuit opened, budget thresholds, invalid webhook signatures, and others).
- **Dashboards:** 3 dashboards as JSON (now, usage and cost, model calls).
- **Tests on the telemetry itself.** Terraform and the Monitoring API accept a misspelled label, and the
  alert then never fires. `AlertsTest`, `DashboardsTest` and `LogMetricsCatalogTest` check the Terraform
  and the JSON against the event schemas; `terraform test` runs with a mocked provider.

## Running the tests

```bash
mvn verify
```

More than 1,700 tests. Adapters are tested with the real SDKs against a local HTTP server, not with mocked
libraries. The Firestore tests need the official emulator and are skipped without it:

```bash
curl -fsSL -o firestore-emulator.jar \
  https://storage.googleapis.com/firebase-preview-drop/emulator/cloud-firestore-emulator-v1.22.0.jar
java -jar firestore-emulator.jar --host=127.0.0.1 --port=8085 &
FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 mvn verify
```

CI (`.github/workflows/ci.yml`) has three jobs:

| Job | What it does |
| --- | --- |
| `build` | `mvn -B verify` with the Firestore emulator, and fails if fewer than 95 Firestore tests ran |
| `image` | Checks the base image is pinned by digest and runs `docker build` |
| `infra` | `terraform fmt`, `validate` and `terraform test` for every environment and module |

To run the application you need a credentials file and a business file. Their shape is in
`config/assistant-secrets.example.yml` and `config/assistant-businesses.example.yml`.

## Evals

`evals/chat-web.json` holds 60 question and expected-answer pairs for the web chat, 11 of them in English.
`evals/run_web_chat_evals.py` sends them to a deployed instance and prints each answer next to the
expected one.

It is a regression set read by a person: answers are reviewed by hand, with no automated grader.
Around it, `ChatWebConfigTest` checks in CI that the prompt contains the prices and rules the expected
answers depend on. More in [docs/evals.md](docs/evals.md).

A recent example: ten English questions were added on 12 December 2026. Against the live chat, seven
were answered in English and three in Spanish. A language rule was added to the prompt, with its test,
and after deploying it all ten came back in English.

The prompt under test (`src/main/resources/chat-web.yml`) is the real one behind the live chat on the
author's website, so it carries real prices and sales rules.

## Infrastructure

| Path | What it is |
| --- | --- |
| `infra/modulos/datos` | Firestore with point-in-time recovery, backups and TTL policies |
| `infra/modulos/servicio` | The Cloud Run service, its service account and its secrets |
| `infra/modulos/observabilidad` | Log buckets and sinks, log-based metrics, alerts, dashboards |
| `infra/modulos/registro` | The image registry and the build account |
| `infra/entornos/prd`, `stg` | How the modules are wired per environment |
| `infra/aws/bedrock` | The AWS role for Claude on Bedrock, assumed with a Google identity token |

Project ids, the Meta app id and the AWS role are variables with no default.

## What was removed

Compared with the private repository:

- **Its git history.** This repository starts from a clean copy.
- **Real business profiles** and the tests that loaded them (three test classes, and one test in
  `DemosConfigTest`). Tests that used a real business as a fixture now use an invented one. The
  businesses that remain (`barberia-norte`, `barberia-centro`, `estudio-nora`, `peluqueria-lola`,
  `autoescuela-sol`) are invented.
- **Business documents**: plans, outreach, drafts.
- **Operations of the author's accounts**: deploy scripts, Cloud Build pipelines, the deploy workflow,
  runbooks, the automatic-deploy Terraform module and the `ops` environment.
- **Design documents in Spanish** (architecture, event design, booking, voice). Code comments still
  refer to some of them by path, for example `docs/pendientes.md` or `infra/README.md`.
- **Identifiers**: cloud project ids, account numbers and Meta ids were replaced with placeholders, and
  one client name was removed from the web chat prompt and from one expected answer in the eval set.

## License

No license is granted. All rights reserved. The source is published for review only.
