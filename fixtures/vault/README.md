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

## `v10.vault`

- **Format version:** `2` (`CIDOVLT\x02`, streaming `AES_256_GCM` in `65536`-byte chunks with per-chunk nonce & AAD)
- **Room `schemaVersion`:** `10` (`identityHash = aea3117c5f858717eefac463441ecb77`)
- **App version:** `1.7` (`appVersionCode = 10700`)
- **KDF (production params):** Argon2id v19 (`memoryKiB = 65536`, `iterations = 3`, `parallelism = 1`)
- **Test password:** `cido-synthetic-v10-fixture`
- **Payload size (SQLite3 raw):** `495616` bytes (`8` chunks of `65536` bytes)
- **Payload SHA-256:** `8c2e236be45644e7d62098152021e1839c3e974062ab34e9018ad7d37350a3fa`
- **Fixture size (`.vault`):** `496190` bytes
- **Fixture SHA-256:** `2edc30c6a3caee758bb068ea178a91c091fd69a54693790f5c4754be68f67cae`

### Contents (all synthetic)
- 1 `local_profile` (`Usuario Sintetico v10`, `SLATE_INDIGO`, `price_comparison_window = 'DAYS_30'`, `seen_tutorials_json = '["choice_v1"]'`)
- 1 `accounts` (`acc_default` / `Conta Principal`)
- 6 `categories` (subset of `DefaultPfCategories`)
- 1 `budgets` (`cat_alimentacao`, `2026-12`, `150000` cents)
- 1 `goals` (`Reserva Sintetica v10`, `800000` target / `250000` current)
- 140 `transactions` + 140 `transaction_sources` (exercises multi-chunk `.vault v2` streaming > `64 KiB`)
- 1 `catalog_products` (`Arroz Tio Joao 5kg`, `mass_mg = 5000000`), 1 completed `shopping_sessions` (`Mercado Sintetico Central`), 1 `shopping_session_items`, and 1 `product_price_observations` (`RETAIL`)

## `v11.vault`

- **Format version:** `2` (`CIDOVLT\x02`, streaming `AES_256_GCM` in `65536`-byte chunks with per-chunk nonce & AAD)
- **Room `schemaVersion`:** `11` (`identityHash = aea3117c5f858717eefac463441ecb77`, updated on KSP sync if needed)
- **App version:** `1.7` (`appVersionCode = 10700`)
- **KDF (production params):** Argon2id v19 (`memoryKiB = 65536`, `iterations = 3`, `parallelism = 1`)
- **Test password:** `cido-synthetic-v11-fixture`
- **Payload size (SQLite3 raw):** `516096` bytes (`8` chunks of `65536` bytes)
- **Payload SHA-256:** `5daebb20c77cb194bff3ac93090594ec2073b458f75c4b22c65b7832bfd02f7b`
- **Fixture size (`.vault`):** `516670` bytes
- **Fixture SHA-256:** `e582a52ddb16b1a754f8d25f603cc387d77a1f79187e455aec944cc497e006e0`

### Contents (all synthetic)
- 1 `local_profile` (`Usuario Sintetico v11`, `SLATE_INDIGO`, `price_comparison_window = 'DAYS_30'`, `seen_tutorials_json = '["choice_v1"]'`)
- 1 `accounts` (`acc_default` / `Conta Principal`), 6 `categories`, 1 `budgets`, 1 `goals`
- 140 `transactions` + 140 `transaction_sources` (exercises multi-chunk `.vault v2` streaming > `64 KiB`)
- 2 `catalog_products` (1 global EAN-13 `7891000100103`, 1 bulk `Banana Prata` with `ean_gtin = NULL`), 1 `store_product_codes` (`mercado sintetico central`, `4011` -> `catprod_v11_bulk`), 1 completed `shopping_sessions`, 2 `shopping_session_items` with `ean_gtin` / `store_internal_code` / `receipt_item_number`, and 1 `product_price_observations` (`RETAIL`)
