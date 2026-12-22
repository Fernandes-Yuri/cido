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

## `v3.vault`

- **Format version:** `1` (`JOTAVLT\x01`, `AES_256_GCM` with header AAD)
- **Room `schemaVersion`:** `3` (`identityHash = 15eafbe4f93d146397b3c444ec25075d`)
- **App version:** `1.0` (`appVersionCode = 10000`)
- **KDF (production params):** Argon2id v19 (`memoryKiB = 65536`, `iterations = 3`, `parallelism = 1`)
- **Test password:** `jota-synthetic-v3-fixture`
- **Payload size (SQLite3 raw):** `258048` bytes
- **Payload SHA-256:** `75d91a550ae20fcbc467ef5ce3072b0ae75e7b45b902d565ab658b544049df4f`
- **Fixture size (`.vault`):** `258481` bytes
- **Fixture SHA-256:** `5ce72ba83343ac3d6a158fef8c76e298fda81282b8057b874bd60398a950300f`

### Contents (all synthetic)
- 1 `local_profile` (`Usuario Sintetico v3`, `DEEP_EMERALD`, `price_comparison_window = 'DAYS_30'`)
- 1 `accounts` (`acc_default` / `Conta Principal`)
- 6 `categories` (subset of `DefaultPfCategories`)
- 1 `budgets` (`cat_alimentacao`, `2026-12`, `120000` cents)
- 1 `goals` (`Reserva Sintetica`, `500000` target / `150000` current)
- 2 `transactions` (`EXPENSE` `5180` cents + `INCOME` `450000` cents) with matching `transaction_sources`
- 2 completed `shopping_sessions` + 2 structured `shopping_session_items` (two brands, identical `5kg` rice, `mass_mg = 5000000`)
- 1 `product_aliases` (`SAME_PRODUCT` coffee rule)
