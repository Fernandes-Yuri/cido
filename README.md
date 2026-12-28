# Cido

Aplicativo Android nativo de **Finanças Pessoais 100% on-device (local-first)** e gratuito — sem paywalls, assinaturas, anúncios, login remoto ou servidores próprios.

> **Status:** em validação na versão `1.7`.

## Princípios

- **Local-first & zero-knowledge:** dados em Room + SQLCipher no dispositivo e backup opcional `.vault` (Argon2id + AES-256-GCM).
- **Zero perda em atualização:** proibido `fallbackToDestructiveMigration()`; migrações explícitas e testadas desde o primeiro commit.
- **Privacidade:** sem rastreadores, sem telemetria e sem envio automático de dados financeiros.

## Backup opcional no Google Drive (`drive.appdata`)

Por padrão, todos os backups `.vault` ficam **100% locais via Storage Access Framework (SAF)** sem depender de Google Play Services ou conexão com a internet. O módulo `:core:vault` permanece livre de dependências do Google Play Services.

Para habilitar o backup opcional **zero-knowledge** na pasta privada `appDataFolder` do Google Drive em builds próprios:

1. No **Google Cloud Console**, ative a **Google Drive API**.
2. Configure a **OAuth consent screen** solicitando exclusivamente o escopo `https://www.googleapis.com/auth/drive.appdata`.
3. Em **Credentials → Create Credentials → OAuth client ID**, crie um cliente do tipo **Android**:
   - **Package name:** `br.com.cido`
   - **SHA-1 certificate fingerprint:** impressão digital da sua keystore de `debug` ou `release` (`keytool -list -v -keystore ...`).
4. **Nunca** comite `google-services.json`, keystores (`.jks`), senhas ou tokens no repositório.

O arquivo enviado é exatamente o mesmo snapshot `.vault` v2 cifrado em streaming no aparelho (Argon2id + AES-256-GCM, com leitura retroativa de `v1`). O token OAuth permanece apenas em memória durante a sessão.

## Contribuindo

- Branches `feat/*`, `fix/*`, `ops/*` com Pull Request para `main`.
- Commits seguindo Conventional Commits.
- Nunca envie credenciais, keystores ou extratos financeiros reais em Pull Requests.

## Site Oficial, Privacidade e Licença

- **Site oficial:** https://cido.web.app
- **Política de Privacidade:** https://cido.web.app/privacidade (também em [PRIVACY_POLICY.md](PRIVACY_POLICY.md), alinhada ao formulário Data Safety do Google Play Console).
- **Termos de Uso:** https://cido.web.app/termos
- **Licença:** distribuído sob a licença **Apache License 2.0** — veja [LICENSE](LICENSE).
