# Web chats of client businesses

One file per client, `<id>.yml`, copied from one of the two templates:

- `config/chat-web-negocio.example.yml` if the business already has the WhatsApp assistant: same id as the
  business, and only its websites. Its profile and budget are the WhatsApp ones.
- `config/chat-web-cliente.example.yml` otherwise: its name and what the chat knows about the business.

The rules of a web chat and the default limits live in `src/main/resources/chat-web-plantilla.yml`, not in each
file. `ChatWebClientesConfigTest` checks every file in this folder: the id matches the file name, the chat is
enabled, its origins are https, it does not repeat the shared rules or carry phone numbers, and the most the
website can spend in a month stays under a third of the business budget.

This public copy ships no client files, only the templates.
