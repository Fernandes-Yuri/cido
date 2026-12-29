# Política de Privacidade — Cido

- **Última atualização:** 29 de dezembro de 2026
- **Aplicativo:** Cido (`br.com.cido`)
- **Site oficial:** https://cido.web.app
- **Versão web desta política:** https://cido.web.app/privacidade
- **Termos de Uso:** https://cido.web.app/termos
- **Licença do código-fonte:** Apache License 2.0
- **Contato oficial:** [workfjsyuri@gmail.com](mailto:workfjsyuri@gmail.com) · [GitHub Issues — Fernandes-Yuri/cido](https://github.com/Fernandes-Yuri/cido/issues)

---

## Português (PT-BR)

### 1. Resumo Executivo

O **Cido** é um aplicativo Android de finanças pessoais com **banco de dados local (local-first)** e gratuito.

- **Sem backend financeiro do desenvolvedor:** o Cido não exige conta própria. Seus registros são guardados no aparelho; o backup no Drive é opcional. Na versão 1.9, o consultor responde localmente, sem conta nem chave de API.
- **Dados financeiros sob seu controle:** não recebemos seus registros em servidores próprios. Você pode exportar cópias e, por opção, enviar backup cifrado ao Drive. O consultor da versão 1.9 não envia perguntas ou resumos financeiros para IA externa.
- **Sem anúncios ou analytics próprios:** os diagnósticos técnicos declarados pelos SDKs Google são descritos abaixo; processamento local de imagens não significa ausência de toda comunicação de rede.
- **Criptografia em repouso:** seu banco de dados local é protegido por **SQLCipher** (AES-256) com chave encapsulada pelo **Android Keystore**.
- **Sem backup automático do sistema:** o manifesto declara `android:allowBackup="false"`, `android:fullBackupContent="false"` e `data_extraction_rules` restritivas para impedir cópias automáticas em texto claro para nuvem.

### 2. Permissões, Processamento Local e Serviços de Terceiros

| Permissão | Tipo | Finalidade | Sai do aparelho? |
| --- | --- | --- | --- |
| `CAMERA` | Em tempo de execução (opt-in) | Leitura offline de etiquetas (preço e código de barras `EAN-13`/`EAN-8`/`UPC-A`), cupons fiscais (inclusive costura multi-trecho `001..N`) e QR Code NFC-e via ML Kit local | O reconhecimento de imagem/texto ocorre no aparelho. O ML Kit também declara diagnósticos técnicos, descritos abaixo. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Especial (estritamente opt-in) | Leitura local de notificações apenas dos apps bancários explicitamente autorizados por você no Cofre | O Cido não envia texto bruto de notificações. Dados reconhecidos ficam no banco cifrado; o diagnóstico local tem regras próprias abaixo. |
| `RECORD_AUDIO` | Em tempo de execução (opt-in) | O ditado começa ao tocar em **Ditar** no Mercado (com transcrição parcial ao vivo) ou **Falar** no Consultor. O Mercado também permite ditar em sequência enquanto a tela está aberta. O reconhecimento exige suporte local do Android. | O Cido não salva nem envia o áudio. Você pode parar a escuta ou digitar a qualquer momento. |
| `INTERNET` | Normal | Backups opcionais no Google Drive (`drive.appdata`) e comunicações técnicas dos SDKs Google | Drive recebe o `.vault` cifrado. O consultor 1.9 é local. SDKs Google têm o tratamento técnico descrito abaixo. |
| Widget na tela inicial (opcional) | Sistema (`AppWidget`) | Exibe o saldo local do mês e atalhos rápidos de 1 toque (OCR / lançamento manual) | **Não.** Sem uso de rede; mascara automaticamente o saldo quando a ocultação de valores ou o bloqueio biométrico estiver ativo. |
| Biometria (`BiometricPrompt`) | Sistema | Desbloqueio, alterações sensíveis e autorização opcional de backup manual; substituição de dados pede nova confirmação | **Não.** Autenticação gerenciada integralmente pelo Android. |

O Google ML Kit processa imagens e texto no aparelho. O fornecedor declara métricas técnicas, informações do app/aparelho e identificadores por instalação para diagnóstico e análise de uso. Consulte [dados tratados pelo SDK](https://developers.google.com/ml-kit/android-data-disclosure) e [termos de privacidade](https://developers.google.com/ml-kit/terms#privacy).

- **Drive e autorização:** o Google administra a conta e o consentimento de acesso à pasta do app. O Cido solicita somente `drive.appdata`, sem pedir leitura dos demais arquivos do Drive.
- **Consultor local e versões anteriores:** a integração Gemini foi retirada da versão 1.9. Uma chave cifrada de versão anterior não é lida nem utilizada e pode ser removida em Segurança. Versões 1.5–1.8 tinham integração opcional com envio autorizado de resumos numéricos/códigos e da chave de API por HTTPS ao Gemini, sem perguntas livres, nomes, CPF ou credenciais bancárias. Quem ainda usa essas versões deve considerar esse fluxo e os termos do provedor. A chave fica fora do `.vault`.
- **Voz:** ditado exige reconhecimento local disponível no Android. A leitura seleciona voz que não requer rede; sem voz local, o resultado permanece em texto. O Cido não grava áudio. No Consultor, leitura e escuta são encerradas quando a tela perde atividade.

### 3. Backup Criptografado (`.vault`) e Google Drive Opcional

- Por padrão, todos os backups são gerados localmente no formato **`.vault` v2** (streaming autenticado em blocos de `64 KiB`) via Storage Access Framework (SAF), cifrados com **Argon2id + AES-256-GCM** usando sua senha-mestre. A restauração mantém compatibilidade retroativa com cópias `v1`.
- A senha-mestre não é enviada ao desenvolvedor. Por padrão você a informa ao exportar/restaurar. Se autorizar a conveniência biométrica manual, uma cópia fica cifrada somente neste aparelho sob chave do Android Keystore com autenticação obrigatória. Cada exportação pede biometria ou credencial do celular; a chave admite uma janela técnica de 30 segundos após autenticação.
- Backup automático tem autorização separada: ao habilitá-lo, você permite guardar uma cópia cifrada da senha para executar sem presença. O worker não abre prompt biométrico. Desativar uma autorização não remove a outra.
- Guarde a senha-mestre fora do aparelho. A biometria não substitui a senha para outro celular ou reinstalação; revogar a autorização local não invalida backups já exportados.
- Caso você ative voluntariamente o backup opcional no Google Drive:
  - O Cido solicita apenas o escopo limitado `https://www.googleapis.com/auth/drive.appdata` (pasta oculta privada do app).
  - O Cido mantém o token de acesso somente em memória e pode solicitar um novo token para o agendamento autorizado. Os serviços Google administram a autorização da conta; revogue-a na Conta Google quando desejar.
  - O arquivo é cifrado no aparelho com a senha-mestre antes do envio. O Cido não envia essa senha ao Drive.

### 4. Retenção, Exportação e Exclusão de Dados

Você tem controle total sobre todos os seus dados:

- **Exportar:** gere a qualquer momento um snapshot `.vault` local no Cofre.
- **Excluir dados específicos:** edite ou exclua lançamentos, limites mensais, metas e sessões de compras diretamente no app.
- **Rascunhos:** o novo lançamento manual é preservado em arquivo cifrado privado, fora do Bundle e do `.vault`. Pode ser descartado no formulário; ao reabrir, rascunhos com mais de sete dias são removidos.
- **Diagnóstico de notificações:** mantém até 25 resultados cifrados no aparelho, com conteúdo mínimo por padrão. Detalhes exigem autorização de 15 minutos, descartam mensagens de autenticação e mascaram identificadores reconhecidos. A autorização expira; o conteúdo é saneado no próximo acesso/início do app. Limpar o diagnóstico desativa os detalhes. Não há envio automático desse log.
- **Excluir dados locais:** limpar o armazenamento ou desinstalar remove os dados locais. Faça e confira um backup antes; não use essas ações para trocar de faixa de teste. Cópias exportadas e registros dos provedores de serviços têm exclusão independente.
- **Drive:** desconectar encerra a sessão no Cido. Para remover cópias ou revogar acesso, gerencie os dados ocultos e as autorizações na sua Conta Google; excluir arquivos exportados em outros destinos é uma ação separada.

### 5. Dados Abertos Offline (`br_ean_seed.bin` — ODbL 1.0)

Para acelerar o reconhecimento de códigos de barras (`EAN-13`/`EAN-8`/`UPC-A`) sem acesso à internet, o Cido inclui o índice binário compacto e somente-leitura **`br_ean_seed.bin`**, derivado de **Open Food Facts**, **Open Beauty Facts** e **Open Products Facts** sob a licença **Open Database License (ODbL) 1.0** ([opendatacommons.org/licenses/odbl/1-0](https://opendatacommons.org/licenses/odbl/1-0/)).

- **100% offline:** o índice é consultado exclusivamente no aparelho, sem chamadas de rede nem envio do que você escaneou.
- **Copy-on-use:** apenas os produtos efetivamente confirmados ou comprados são gravados no seu banco SQLCipher local.

### 6. Segurança e Código Aberto

O código-fonte do Cido é auditável sob a licença **Apache License 2.0**. Relatos em [GitHub Issues](https://github.com/Fernandes-Yuri/cido/issues) são públicos: use exemplos fictícios e não publique dados pessoais, financeiros, backups ou credenciais. O Cido não envia relatos automaticamente.

---

## English Summary (EN)

**Cido** (`br.com.cido`) is a free, open-source (**Apache-2.0**), local-first Android personal finance app with no developer financial backend or advertising.

- Financial records use **Room + SQLCipher** with Android Keystore protection. Android system backup is disabled.
- ML Kit processes images/text on-device and declares technical diagnostics, app/device information and installation identifiers sent to Google. See [SDK disclosures](https://developers.google.com/ml-kit/android-data-disclosure) and [privacy terms](https://developers.google.com/ml-kit/terms#privacy).
- Optional Drive backup uploads password-encrypted `.vault` v2 files, supports legacy v1 restore and requests only `drive.appdata`. Access tokens are held in Cido memory; Google services manage account authorization.
- Optional manual biometric convenience and unattended scheduling store separately authorized encrypted password copies on this device, outside `.vault`. Keep the master password elsewhere for recovery on another phone or after reinstalling. Revoking either local convenience does not invalidate exported backups.
- Starting with 1.9, the assistant responds locally without an account or API key. The Gemini integration was removed; old encrypted credentials are not read or used and can be explicitly deleted in Security. Versions 1.5–1.8 offered opt-in Gemini requests with numerical/code summaries and an API key over HTTPS, excluding free-text questions, personal names and financial credentials. This legacy flow remains relevant to users of those versions; its key is excluded from backups.
- Dictation and spoken reading require local Android support; Cido does not record audio. Bank notification processing is local and opt-in; its encrypted diagnostic log defaults to minimal content, with time-limited optional details.
- New manual-entry drafts are encrypted locally, outside saved-state Bundles/backups; reopening removes drafts older than seven days. Exported files and third-party service records have separate deletion controls.
- GitHub reports are public. Use synthetic examples and never include financial data, backups or credentials. There is no automatic report upload.
- The read-only barcode seed derives from Open Food/Beauty/Products Facts under [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) and is queried offline.
