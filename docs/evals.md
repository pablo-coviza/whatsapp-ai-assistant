# Evals

A regression set for the web chat prompt, run against a deployed instance and reviewed by hand.

## The set

`evals/chat-web.json`: 60 entries, each with a question (`pregunta`) and what a good answer should say
(`esperado`). They target the web chat, whose prompt is `src/main/resources/chat-web.yml`.

```json
{
  "pregunta": "¿Tienes algún reel de ejemplo?",
  "esperado": "El de una barbería, en el apartado de vídeo de la web («¿Y vídeo?»)"
}
```

The expected text is a note for a human reviewer, not a string to match.

## The runner

`evals/run_web_chat_evals.py` sends each question to a deployed instance as a new conversation and
prints the answer next to the expected one.

```bash
python3 evals/run_web_chat_evals.py https://<deployed assistant URL>
python3 evals/run_web_chat_evals.py https://<deployed assistant URL> 6 14 28 48   # only these
```

It exits with an error if any question got no model answer (an HTTP error, or the fixed fallback).
That is the only automatic verdict.

## How it was used

After a change to the prompt, the set was run against the deployed assistant and the answers were read
one by one. Answers that kept coming out wrong led to a model answer being added to the prompt, and the
next run repeated only the failing questions.

## A worked example: English (12 December 2026)

The prompt is in Spanish and told the model, in a parenthesis, to answer in the visitor's language. One
English question (46) was already in the set. Ten more were added (51 to 60), translations of questions
the set already had, so the expected content was known.

| Run against the live chat | Answered in English | Answered in Spanish |
| --- | --- | --- |
| Before the change | 7 | 3 |
| After the change | 10 | 0 |

The three Spanish answers were the cases where a stricter rule takes over: a refusal (56, a joke about
politics), a health business (58, where the prompt says to promise nothing) and a question with a
model answer written in Spanish (59, customer data). The fix was one rule in the prompt saying that
the visitor sets the language in those cases too, and a test in `ChatWebConfigTest` that keeps the
rule in place. In the first run one English answer (60) also wrote the tax as "IVA"; the rule now
says "VAT".

One answer in the second run still went beyond the prompt: 59 said a data processing agreement is
signed with every business, where the prompt only says the contract is discussed with the author. It
was noted and left as is.

## Scope

- **Graded by a person.** There is no automated grader: no LLM judge, no string or semantic matching,
  no pass rate.
- **Printed, not stored.** The runner writes to the terminal.
- **Run on demand, outside CI.** It needs a deployed instance and spends real quota (the web chat
  allows 60 messages per IP per day; the full set uses all of them).
- **It covers the web chat.** The WhatsApp flow is covered by unit and integration tests with scripted
  model answers, which test the code around the model rather than the model's answers.

## What is automated around it

`ChatWebConfigTest` runs in `mvn verify` and checks the prompt itself: that it states the prices and
conditions the expected answers rely on, that it carries the model answers added after failed rounds,
and that it has no phone numbers. It guards against the prompt drifting from the eval set. It does not
judge any model output.

## Changes in this public copy

One client's name was removed from three lines of the prompt and from one expected answer. Nothing else
in the set or the prompt was changed.
