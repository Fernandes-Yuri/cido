# Synthetic `.vault` Fixtures

This directory contains **100% synthetic** frozen `.vault` snapshots used exclusively for automated regression testing of backward-compatible decryption and Room schema migration. Never store real personal data here.

## `v2.vault`

- **Format version:** `1` (`JOTAVLT\x01`, `AES_256_GCM` with header AAD)
- **Room `schemaVersion`:** `2` (`identityHash = 90f365817e1ca371a41ce0279ef02b07`)
- **App version:** `1.0.0` (`appVersionCode = 10000`)
- **KDF (production params):** Argon2id v19 (`memoryKiB = 65536`, `iterations = 3`, `parallelism = 1`)
- **Test password:** `jota-synthetic-v2-fixture`
- **Payload size (SQLite3 raw):** `237568` bytes
- **Payload SHA-256:** `99ca3f4389096ecc8be46e289d78f7e048977fe531af27fac0a652c430db7118`
- **Fixture size (`.vault`):** `238003` bytes
- **Fixture SHA-256:** `337035e2d0ea85b4c4772764150afba71f047cc2233797e7190b9f6291cd8c38`

### Contents (all synthetic)
- 1 `local_profile` (`Usuario Sintetico v2`, `SLATE_INDIGO`)
- 1 `accounts` (`acc_default` / `Conta Principal`)
- 6 `categories` (subset of `DefaultPfCategories`)
- 1 `budgets` (`cat_alimentacao`, `2026-12`, `120000` cents)
- 1 `goals` (`Reserva Sintetica`, `500000` target / `125000` current)
- 2 `transactions` (`EXPENSE` `8450` cents + `INCOME` `450000` cents) with matching `transaction_sources`
