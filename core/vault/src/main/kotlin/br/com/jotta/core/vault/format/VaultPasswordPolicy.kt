package br.com.jotta.core.vault.format

/**
 * Local master-password policy for `.vault` backups.
 *
 * Operates directly on [CharArray] so passwords are never converted into immutable [String]
 * instances. Callers remain responsible for zeroing buffers after use.
 */
object VaultPasswordPolicy {
    const val MIN_LENGTH: Int = 10
    const val RECOMMENDED_LENGTH: Int = 12

    enum class PasswordStrength {
        TOO_SHORT,
        WEAK,
        FAIR,
        STRONG,
    }

    fun validateForExport(password: CharArray) {
        require(password.size >= MIN_LENGTH) {
            "A senha-mestre precisa ter pelo menos $MIN_LENGTH caracteres."
        }
    }

    fun evaluateStrength(password: CharArray): PasswordStrength {
        if (password.size < MIN_LENGTH) return PasswordStrength.TOO_SHORT

        var hasLower = false
        var hasUpper = false
        var hasDigit = false
        var hasSymbol = false

        for (ch in password) {
            when {
                ch.isLowerCase() -> hasLower = true
                ch.isUpperCase() -> hasUpper = true
                ch.isDigit() -> hasDigit = true
                else -> hasSymbol = true
            }
        }

        val classes = (if (hasLower) 1 else 0) +
            (if (hasUpper) 1 else 0) +
            (if (hasDigit) 1 else 0) +
            (if (hasSymbol) 1 else 0)

        return when {
            password.size >= RECOMMENDED_LENGTH && classes >= 3 -> PasswordStrength.STRONG
            password.size >= 16 && classes >= 2 -> PasswordStrength.STRONG
            classes >= 2 -> PasswordStrength.FAIR
            else -> PasswordStrength.WEAK
        }
    }
}
