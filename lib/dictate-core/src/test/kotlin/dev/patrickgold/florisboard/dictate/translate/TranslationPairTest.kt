package dev.patrickgold.florisboard.dictate.translate

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class TranslationPairTest : FunSpec({
    test("a text already in the target language goes the other way") {
        TranslationPair.otherThan("cs", away = "cs") shouldBe "ru"
        TranslationPair.otherThan("en", away = "cs") shouldBe "ru"
        TranslationPair.otherThan("ru", away = "en") shouldBe "en"
    }

    test("without a foreign language used before it is Czech") {
        TranslationPair.otherThan("ru", away = "") shouldBe "cs"
        TranslationPair.otherThan("ru", away = "ru") shouldBe "cs"
        TranslationPair.otherThan("ru", away = "xx") shouldBe "cs"
    }

    test("knows the languages of the layouts") {
        TranslationPair.codeOf("ru-RU") shouldBe "ru"
        TranslationPair.codeOf("en") shouldBe "en"
        TranslationPair.codeOf("fr-FR") shouldBe null
    }

    test("has a flag for every language") {
        TranslationPair.ALL.all { TranslationPair.flagOf(it) != null } shouldBe true
        TranslationPair.flagOf("cs") shouldBe "\uD83C\uDDE8\uD83C\uDDFF"
    }
})
