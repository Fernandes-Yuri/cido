# Jota

Aplicativo Android nativo de **Finanças Pessoais 100% on-device (local-first)** e gratuito — sem paywalls, assinaturas, anúncios, login remoto ou servidores próprios.

> **Status:** em desenvolvimento (`v1.0`).

## Princípios

- **Local-first & zero-knowledge:** dados em Room + SQLCipher no dispositivo e backup opcional `.vault` (Argon2id + AES-256-GCM).
- **Zero perda em atualização:** proibido `fallbackToDestructiveMigration()`; migrações explícitas e testadas desde o primeiro commit.
- **Privacidade:** sem rastreadores, sem telemetria e sem envio automático de dados financeiros.

## Contribuindo

- Branches `feat/*`, `fix/*`, `ops/*` com Pull Request para `main`.
- Commits seguindo Conventional Commits.
- Nunca envie credenciais, keystores ou extratos financeiros reais em Pull Requests.

## Licença

Distribuído sob a licença **Apache License 2.0** — veja [LICENSE](LICENSE).
