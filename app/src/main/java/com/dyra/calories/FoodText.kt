package com.dyra.calories

/**
 * Нормализация текста и нечёткое сравнение для поиска продуктов.
 * Чистый Kotlin без Android, чтобы логику можно было проверять тестами на JVM.
 */
object FoodText {

    private val nonWord = Regex("[^a-zа-я0-9]+")

    // Формы одного способа готовки сводятся к одному слову:
    // «отварная», «варёный» → «варен»; «жареная», «обжаренный» → «жарен» и т.д.
    private const val ADJ = "(ый|ий|ая|яя|ое|ее|ые|ие|ой|ого|ую|ых|ом|ым)?"
    private val canonicalForms = listOf(
        Regex("^(от)?вар(ен{1,2}|н)$ADJ$") to "варен",
        Regex("^(об|за)?жарен{1,2}$ADJ$") to "жарен",
        Regex("^(за)?печен{1,2}$ADJ$") to "запечен",
        Regex("^(за|по)?тушен{1,2}$ADJ$") to "тушен"
    )

    // Окончания, которые отбрасываем у слов запроса: «яблоки» → «яблок»
    private val endings = listOf(
        "ями", "ами", "ого", "его", "ому", "ему", "ыми", "ими", "ях", "ах",
        "ая", "яя", "ое", "ее", "ые", "ие", "ый", "ий", "ой", "ую", "юю",
        "ов", "ев", "ей", "ам", "ям", "ом", "ем",
        "а", "я", "о", "е", "ы", "и", "у", "ю", "ь", "й"
    )

    /** Нижний регистр, ё → е, всё кроме букв и цифр — пробелы. */
    fun normalize(text: String): String =
        text.lowercase().replace('ё', 'е').replace(nonWord, " ").trim()

    fun canonical(word: String): String =
        canonicalForms.firstOrNull { it.first.matches(word) }?.second ?: word

    /** Слова текста в нормализованной и канонической форме. */
    fun words(text: String): List<String> =
        normalize(text).split(' ').filter { it.isNotEmpty() }.map(::canonical)

    fun stem(word: String): String {
        if (word.length <= 4) return word
        for (ending in endings) {
            if (word.endsWith(ending) && word.length - ending.length >= 3) {
                return word.dropLast(ending.length)
            }
        }
        return word
    }

    /** Расстояние Дамерау—Левенштейна (с перестановкой соседних букв). */
    fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = minOf(value, d[i - 2][j - 2] + 1)
                }
                d[i][j] = value
            }
        }
        return d[a.length][b.length]
    }

    /** Начало слова отличается от term не больше чем на одну опечатку. */
    private fun nearlyStartsWith(word: String, term: String): Boolean {
        for (length in term.length - 1..term.length + 1) {
            if (length < 1 || length > word.length) continue
            if (distance(word.substring(0, length), term) <= 1) return true
        }
        return false
    }

    /** Продукт, заранее разобранный на слова для быстрого сравнения. */
    class Indexed(name: String, keywords: String = "") {
        val nameWords = words(name)
        val keywordWords = words(keywords)
    }

    /** Разобранный поисковый запрос. */
    class Query(text: String) {
        val terms: List<String> = words(text)
        private val stems = terms.map(::stem)

        /** Фрагменты для поиска подстрокой в SQLite (без канонизации, с отброшенными окончаниями). */
        val sqlFragments: List<String> = normalize(text).split(' ')
            .filter { it.isNotEmpty() }
            .map { if (it.length >= 3) stem(it) else it }

        val isEmpty: Boolean get() = terms.isEmpty()

        private fun termScore(index: Int, word: String): Int {
            val term = terms[index]
            val stem = stems[index]
            return when {
                word == term -> 100
                // Другая форма того же слова: «яблоки» — «яблоко»
                stem.length >= 3 && stem(word) == stem -> 95
                word.startsWith(term) -> 85
                stem.length >= 3 && word.startsWith(stem) -> 70
                term.length >= 3 && word.contains(term) -> 55
                term.length >= 4 && nearlyStartsWith(word, term) -> 40
                else -> 0
            }
        }

        /**
         * Главное слово продукта — первое слово названия или первый синоним
         * («картошка» у картофеля). Если оно совпадает с каким-либо словом
         * запроса, это почти наверняка искомый продукт; если только начинается
         * с первого слова запроса (его ещё дописывают) — бонус меньше.
         */
        private fun leadBonus(firstName: String?, firstKeyword: String?): Int {
            val leads = listOfNotNull(firstName, firstKeyword)
            if (leads.any { lead -> terms.indices.any { termScore(it, lead) >= 95 } }) return 25
            if (firstName != null && termScore(0, firstName) >= 85) return 15
            return 0
        }

        /**
         * Оценка совпадения: 0 — не подходит (каждое слово запроса должно
         * найтись в названии или синонимах); чем больше, тем выше в списке.
         */
        fun score(item: Indexed): Int {
            if (terms.isEmpty()) return 0
            var total = 0
            for (i in terms.indices) {
                val inName = item.nameWords.maxOfOrNull { termScore(i, it) } ?: 0
                val inKeywords = (item.keywordWords.maxOfOrNull { termScore(i, it) } ?: 0) * 9 / 10
                val best = maxOf(inName, inKeywords)
                if (best == 0) return 0
                total += best
            }
            total += leadBonus(item.nameWords.firstOrNull(), item.keywordWords.firstOrNull())
            // Короткие точные названия выше длинных
            total -= item.nameWords.size * 2
            return total.coerceAtLeast(1)
        }
    }
}
