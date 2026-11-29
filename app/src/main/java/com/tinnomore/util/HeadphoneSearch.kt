package com.tinnomore.util

/**
 * Búsqueda "fuzzy" de modelos de auricular contra una lista ya cargada en el
 * dispositivo (para poder refiltrar en cada tecla sin golpear la red).
 *
 * El filtro exige que cada palabra escrita aparezca en algún lugar del
 * nombre (no necesariamente en orden ni contiguas — p. ej. "599 hd" también
 * encuentra "Sennheiser HD 599"), y luego ordena los resultados para que las
 * coincidencias más exactas aparezcan primero: igualdad exacta, luego
 * "empieza con", luego "contiene la frase completa", y por último las que
 * sólo coinciden por palabras sueltas.
 */
object HeadphoneSearch {

    fun rank(query: String, models: List<String>, limit: Int = 25): List<String> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()

        val queryLower = trimmedQuery.lowercase()
        val words = queryLower.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()

        return models.asSequence()
            .mapNotNull { name ->
                val nameLower = name.lowercase()
                val matchesAllWords = words.all { word -> nameLower.contains(word) }
                if (!matchesAllWords) return@mapNotNull null

                val score = when {
                    nameLower == queryLower -> 0
                    nameLower.startsWith(queryLower) -> 1
                    nameLower.contains(queryLower) -> 2
                    else -> 3
                }
                Triple(score, name.length, name)
            }
            .sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
            .map { it.third }
            .take(limit)
            .toList()
    }
}
