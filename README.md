# Cido

Aplicativo Android nativo de **Finanças Pessoais com dados locais (local-first)** e gratuito — sem paywalls, assinaturas, anúncios, conta própria ou backend financeiro do desenvolvedor.

> **Status:** em validação na versão `1.9`. Publicada em **teste aberto na Google Play** (Brasil, 13+): [página na loja](https://play.google.com/store/apps/details?id=br.com.cido) · [adesão pela web](https://play.google.com/apps/testing/br.com.cido).

## Princípios

- **Local-first & zero-knowledge:** dados em Room + SQLCipher no dispositivo e backup opcional `.vault` (Argon2id + AES-256-GCM).
- **Zero perda em atualização:** proibido `fallbackToDestructiveMigration()`; migrações explícitas e testadas desde o primeiro commit.
- **Privacidade:** sem anúncios ou backend financeiro próprio. O consultor responde no aparelho; o Drive é opcional e o ML Kit declara diagnósticos técnicos. Consulte a política para os dados de cada serviço.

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

## Participar dos testes e relatar problemas

O **Cido 1.9** está disponível em **teste aberto na Google Play** (Brasil, 13+): [abrir página na Google Play](https://play.google.com/store/apps/details?id=br.com.cido) ou [entrar no teste pela web](https://play.google.com/apps/testing/br.com.cido). Antes de mudar de faixa, exporte e confira um backup `.vault` e guarde a senha-mestre fora do celular.

Se você já participa do teste interno, use a mesma conta Google, saia do interno e entre no aberto. **Mantenha o app instalado e espere a atualização da Play; não limpe o armazenamento nem reinstale para trocar de teste.** Ao sair de um teste, pode ser necessário aguardar outra versão compatível; não há promessa de retorno a uma versão anterior. [Orientação oficial da Play](https://support.google.com/googleplay/android-developer/answer/9845334?hl=pt-BR).

Relate falhas e sugestões nos [formulários públicos](https://github.com/Fernandes-Yuri/cido/issues/new/choose), com versão, Android, modelo e passos usando dados fictícios. **Não envie extratos, backups, senhas, chaves, CPF, notificações reais ou capturas com dados pessoais.** O app não envia relatos automaticamente. Quando disponível, a página do app na Play também oferece feedback privado ao desenvolvedor.

## Contribuindo

- Branches `feat/*`, `fix/*`, `ops/*` com Pull Request para `main`.
- Commits seguindo Conventional Commits.
- Nunca envie credenciais, keystores ou extratos financeiros reais em Pull Requests.

## Site Oficial, Privacidade e Licença

- **Site oficial:** https://cido.web.app
- **Política de Privacidade:** https://cido.web.app/privacidade (também em [PRIVACY_POLICY.md](PRIVACY_POLICY.md), alinhada ao formulário Data Safety do Google Play Console).
- **Termos de Uso:** https://cido.web.app/termos
- **Licença:** distribuído sob a licença **Apache License 2.0** — veja [LICENSE](LICENSE).
