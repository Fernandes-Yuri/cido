# Política de Privacidade — Cido

- **Última atualização:** 27 de dezembro de 2026
- **Aplicativo:** Cido (`br.com.cido`)
- **Site oficial:** https://cido.web.app
- **Versão web desta política:** https://cido.web.app/privacidade
- **Termos de Uso:** https://cido.web.app/termos
- **Licença do código-fonte:** Apache License 2.0
- **Contato oficial:** [GitHub Issues — Fernandes-Yuri/cido](https://github.com/Fernandes-Yuri/cido/issues)

---

## Português (PT-BR)

### 1. Resumo Executivo

O **Cido** é um aplicativo Android de finanças pessoais **100% local-first (on-device)** e gratuito.

- **Zero servidores próprios:** não possuímos backend, banco de dados na nuvem ou conta de usuário.
- **Zero coleta de dados pessoais ou financeiros:** não coletamos, vendemos, compartilhamos ou transmitimos seus lançamentos, saldos, notas fiscais, fotos ou hábitos de uso.
- **Zero telemetria, analytics ou anúncios:** o aplicativo não inclui SDKs de rastreamento, crash analytics de terceiros ou redes de publicidade.
- **Criptografia em repouso:** seu banco de dados local é protegido por **SQLCipher** (AES-256) com chave encapsulada pelo **Android Keystore**.
- **Sem backup automático do sistema:** o manifesto declara `android:allowBackup="false"`, `android:fullBackupContent="false"` e `data_extraction_rules` restritivas para impedir cópias automáticas em texto claro para nuvem.

### 2. Permissões Solicitadas e Uso Estritamente Local

| Permissão | Tipo | Finalidade | Sai do aparelho? |
| --- | --- | --- | --- |
| `CAMERA` | Em tempo de execução (opt-in) | Leitura offline de etiquetas de preço, cupons fiscais e QR Code NFC-e via ML Kit local | **Não.** Imagens são processadas apenas em memória e descartadas após a leitura. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Especial (estritamente opt-in) | Leitura local de notificações apenas dos apps bancários explicitamente autorizados por você no Cofre | **Não.** O processamento ocorre exclusivamente em memória local; nenhum texto bruto é transmitido. |
| `RECORD_AUDIO` | Em tempo de execução (opt-in) | O ditado começa ao tocar em **Ditar** no Mercado ou **Falar** no Consultor. O Mercado também permite ditar em sequência enquanto a tela está aberta. O reconhecimento exige suporte local do Android. | O Cido não salva nem envia o áudio. Você pode parar a escuta ou digitar a qualquer momento. |
| `INTERNET` | Normal | Utilizada **exclusivamente** após ativação voluntária para: (a) backup zero-knowledge no Google Drive (`drive.appdata`) ou (b) IA opcional **BYOK** (sua própria chave Gemini) | No Drive, apenas o `.vault` cifrado (Argon2id + AES-256-GCM). No BYOK, somente resumos agregados em centavos autorizados mediante consentimento explícito; a chave fica no Android Keystore fora do `.vault`. |
| Widget na tela inicial (opcional) | Sistema (`AppWidget`) | Exibe o saldo local do mês e atalhos rápidos de 1 toque (OCR / lançamento manual) | **Não.** Sem uso de rede; mascara automaticamente o saldo quando a ocultação de valores ou o bloqueio biométrico estiver ativo. |
| Biometria (`BiometricPrompt`) | Sistema | Desbloqueio opcional do aplicativo após o período de carência configurado | **Não.** Autenticação gerenciada integralmente pelo Android. |

### 3. Backup Criptografado (`.vault`) e Google Drive Opcional

- Por padrão, todos os backups são gerados localmente no formato **`.vault`** via Storage Access Framework (SAF), cifrados com **Argon2id + AES-256-GCM** usando sua senha-mestre.
- A senha-mestre **nunca é armazenada** pelo aplicativo nem pelo desenvolvedor.
- Caso você ative voluntariamente o backup opcional no Google Drive:
  - O Cido solicita apenas o escopo restrito `https://www.googleapis.com/auth/drive.appdata` (pasta oculta privada do app).
  - O token OAuth permanece **apenas em memória** durante a sessão atual e nunca é gravado em disco.
  - O arquivo enviado já sai do aparelho **cifrado ponta a ponta (zero-knowledge)**; nem o Google nem o desenvolvedor conseguem ler seu conteúdo.

### 4. Retenção, Exportação e Exclusão de Dados

Você tem controle total sobre todos os seus dados:

- **Exportar:** gere a qualquer momento um snapshot `.vault` local no Cofre.
- **Excluir dados específicos:** edite ou exclua lançamentos, limites mensais, metas e sessões de compras diretamente no app.
- **Excluir tudo:** limpe o armazenamento do aplicativo nas Configurações do Android ou desinstale o Cido. Como não há servidores próprios, nenhum dado permanece em nossa infraestrutura.
- **Remover backups no Drive:** desconecte o Google Drive no Cofre e/ou gerencie os dados ocultos do app nas configurações da sua Conta Google.

### 5. Segurança e Código Aberto

O código-fonte do Cido é auditável sob a licença **Apache License 2.0**. Caso encontre uma vulnerabilidade ou dúvida de privacidade, abra uma issue em [github.com/Fernandes-Yuri/cido/issues](https://github.com/Fernandes-Yuri/cido/issues).

---

## English Summary (EN)

**Cido** (`br.com.cido`) is a free, open-source (**Apache-2.0**), **100% on-device / local-first** Android personal finance app.

- **Data collected:** **None.** Cido operates with zero backend servers, zero user accounts, zero ads, and zero telemetry/analytics SDKs.
- **Local storage & encryption:** All financial records stay inside an encrypted **Room + SQLCipher** database whose key is wrapped by the **Android Keystore**. Android auto-backup is disabled (`android:allowBackup="false"`).
- **Permissions:**
  - `CAMERA` (runtime opt-in): offline on-device ML Kit scanning for shelf labels, receipts, and NFC-e QR codes. Images stay in memory and are never uploaded.
  - `BIND_NOTIFICATION_LISTENER_SERVICE` (strict opt-in): parses notifications solely from banking apps you explicitly add to the allowlist, entirely on-device.
  - `RECORD_AUDIO` (runtime opt-in): Tap **Ditar** in Mercado or **Falar** in the assistant to start on-device dictation. Mercado supports successive phrases while visible. You can stop at any time or type instead. Cido does not save or send audio.
  - `INTERNET`: used **only** after explicit user opt-in for (a) zero-knowledge Google Drive backup (`https://www.googleapis.com/auth/drive.appdata`, client-side Argon2id + AES-256-GCM `.vault`, OAuth token in memory only) or (b) optional **BYOK (Bring Your Own Key)** AI integration (e.g., user's own Gemini API key stored encrypted in Android Keystore inside `noBackupFilesDir`, strictly outside `.vault` backups, sending only minimal aggregated summaries after explicit consent with zero developer backend).
  - Optional Home Screen Widget: displays local monthly balance masked whenever hide-balance or biometric lock is enabled, with zero network usage.
  - Biometric unlock (`BiometricPrompt`): delegated entirely to the Android OS.
- **Deletion & control:** Because no developer server exists, uninstalling the app or clearing app storage permanently deletes all local data.
- **Contact:** [github.com/Fernandes-Yuri/cido/issues](https://github.com/Fernandes-Yuri/cido/issues).
