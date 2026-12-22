# Política de Privacidade — Jota

- **Última atualização:** 22 de dezembro de 2026
- **Aplicativo:** Jota (`br.com.jotta`)
- **Site oficial:** https://jota-br.web.app
- **Versão web desta política:** https://jota-br.web.app/privacidade
- **Termos de Uso:** https://jota-br.web.app/termos
- **Licença do código-fonte:** Apache License 2.0
- **Contato oficial:** [GitHub Issues — Fernandes-Yuri/jota](https://github.com/Fernandes-Yuri/jota/issues)

---

## Português (PT-BR)

### 1. Resumo Executivo

O **Jota** é um aplicativo Android de finanças pessoais **100% local-first (on-device)** e gratuito.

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
| `INTERNET` | Normal | Utilizada **exclusivamente** caso você opte por conectar sua própria conta do Google Drive para backup zero-knowledge (`drive.appdata`) | Apenas o arquivo `.vault` cifrado (Argon2id + AES-256-GCM) quando você toca em enviar/restaurar. |
| Biometria (`BiometricPrompt`) | Sistema | Desbloqueio opcional do aplicativo após o período de carência configurado | **Não.** Autenticação gerenciada integralmente pelo Android. |

### 3. Backup Criptografado (`.vault`) e Google Drive Opcional

- Por padrão, todos os backups são gerados localmente no formato **`.vault`** via Storage Access Framework (SAF), cifrados com **Argon2id + AES-256-GCM** usando sua senha-mestre.
- A senha-mestre **nunca é armazenada** pelo aplicativo nem pelo desenvolvedor.
- Caso você ative voluntariamente o backup opcional no Google Drive:
  - O Jota solicita apenas o escopo restrito `https://www.googleapis.com/auth/drive.appdata` (pasta oculta privada do app).
  - O token OAuth permanece **apenas em memória** durante a sessão atual e nunca é gravado em disco.
  - O arquivo enviado já sai do aparelho **cifrado ponta a ponta (zero-knowledge)**; nem o Google nem o desenvolvedor conseguem ler seu conteúdo.

### 4. Retenção, Exportação e Exclusão de Dados

Você tem controle total sobre todos os seus dados:

- **Exportar:** gere a qualquer momento um snapshot `.vault` local no Cofre.
- **Excluir dados específicos:** edite ou exclua lançamentos, limites mensais, metas e sessões de compras diretamente no app.
- **Excluir tudo:** limpe o armazenamento do aplicativo nas Configurações do Android ou desinstale o Jota. Como não há servidores próprios, nenhum dado permanece em nossa infraestrutura.
- **Remover backups no Drive:** desconecte o Google Drive no Cofre e/ou gerencie os dados ocultos do app nas configurações da sua Conta Google.

### 5. Segurança e Código Aberto

O código-fonte do Jota é auditável sob a licença **Apache License 2.0**. Caso encontre uma vulnerabilidade ou dúvida de privacidade, abra uma issue em [github.com/Fernandes-Yuri/jota/issues](https://github.com/Fernandes-Yuri/jota/issues).

---

## English Summary (EN)

**Jota** (`br.com.jotta`) is a free, open-source (**Apache-2.0**), **100% on-device / local-first** Android personal finance app.

- **Data collected:** **None.** Jota operates with zero backend servers, zero user accounts, zero ads, and zero telemetry/analytics SDKs.
- **Local storage & encryption:** All financial records stay inside an encrypted **Room + SQLCipher** database whose key is wrapped by the **Android Keystore**. Android auto-backup is disabled (`android:allowBackup="false"`).
- **Permissions:**
  - `CAMERA` (runtime opt-in): offline on-device ML Kit scanning for shelf labels, receipts, and NFC-e QR codes. Images stay in memory and are never uploaded.
  - `BIND_NOTIFICATION_LISTENER_SERVICE` (strict opt-in): parses notifications solely from banking apps you explicitly add to the allowlist, entirely on-device.
  - `INTERNET`: used **only** if you explicitly opt in to zero-knowledge Google Drive backup (`https://www.googleapis.com/auth/drive.appdata`). Only the client-side encrypted `.vault` file (Argon2id + AES-256-GCM) is transmitted. The OAuth token is kept in memory only.
  - Biometric unlock (`BiometricPrompt`): delegated entirely to the Android OS.
- **Deletion & control:** Because no developer server exists, uninstalling the app or clearing app storage permanently deletes all local data.
- **Contact:** [github.com/Fernandes-Yuri/jota/issues](https://github.com/Fernandes-Yuri/jota/issues).
