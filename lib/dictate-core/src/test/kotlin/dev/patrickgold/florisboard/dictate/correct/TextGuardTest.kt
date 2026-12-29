package dev.patrickgold.florisboard.dictate.correct

import kotlin.test.Test
import kotlin.test.assertEquals

/** The cases of `text_guard.rs` in LLM-dict, so that both keep the same rules. */
class TextGuardTest {
    private fun check(raw: String, out: String, expected: String, vararg known: String) =
        assertEquals(expected, TextGuard.merge(raw, out) { it in known })

    @Test
    fun `punctuation and capitals are taken`() {
        check("Да обучай сколько нужно.", "Да, обучай, сколько нужно.", "Да, обучай, сколько нужно.")
        check("главное— это скорость.", "Главное — это скорость.", "Главное — это скорость.")
    }

    @Test
    fun `a misheard word is taken and another word is not`() {
        check("Это еще работает.", "Это ещё работает.", "Это ещё работает.", "еще")
        check("Подключин в режиме отладки.", "Подключен в режиме отладки.", "Подключен в режиме отладки.")
        check("Книги размечены.", "Книги замечены.", "Книги размечены.")
    }

    @Test
    fun `a word of the dictionary stays`() {
        check("Нужен просто арбитр.", "Нужен просто арбитраж.", "Нужен просто арбитр.", "арбитр")
        check("Поможет уменьшение.", "Поможет уменьшению.", "Поможет уменьшение.", "уменьшение")
        check("арбитр сказал", "Арбитр сказал", "Арбитр сказал", "арбитр")
    }

    @Test
    fun `dropped words come back but stutter does not`() {
        check("будет локально быстро работать.", "будет локально работать.", "будет локально быстро работать.")
        check("я я хотел сказать.", "Я хотел сказать.", "Я хотел сказать.")
        check("Это работает.", "А это работает.", "Это работает.")
        check("Тупо работает.", "Работает.", "Тупо работает.")
    }

    @Test
    fun `names may be written in Latin letters`() {
        check("Открой гитхаб.", "Открой GitHub.", "Открой GitHub.")
        check("Помогает дипсик четыре один флэш.", "Помогает DeepSeek 4.1 Flash.", "Помогает DeepSeek 4.1 Flash.")
        check("Спроси у клод.", "Спроси у Claude.", "Спроси у Claude.")
    }

    @Test
    fun `the end of the phrase and its quotation marks stay`() {
        check("модель хорошо работает?", "Модель хорошо работает.", "Модель хорошо работает?")
        check("меняли их на", "меняли их на.", "меняли их на")
        check("начал её обучать на", "начал её обучать на .", "начал её обучать на")
        check("Вот так.", "Вот так .", "Вот так.")
        check("Это работает также", "Это работает также?", "Это работает также?")
        check("Буквы е-ё как контроль.", "Буквы е-ё как «контроль».", "Буквы е-ё как контроль.")
        check("есть кнопка \"Получить информацию об очках\".", "Есть кнопка «Получить информацию об очках».", "Есть кнопка \"Получить информацию об очках\".")
        check("вот \" знак", "Вот \" знак", "Вот \" знак")
        check("нажать \"Выйти\" и всё", "Нажать Выйти, и всё", "Нажать \"Выйти\", и всё")
    }

    @Test
    fun `loops and empty answers are thrown away`() {
        check("Телы.", "Телы.……Тела.……Тела.……", "Телы.")
        check("Вот ключ.", "Вот ключ вот ключ вот ключ вот ключ.", "Вот ключ.")
        check("", "Для ситема три.", "")
        check("Привет.", "", "Привет.")
    }
}
