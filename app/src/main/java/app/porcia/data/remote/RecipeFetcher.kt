package app.porcia.data.remote

import app.porcia.domain.food.RecipePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Понятная причина, почему рецепт со страницы не получился. */
class RecipeLinkException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Скачивает страницу рецепта и достаёт из неё разметку schema.org Recipe ([RecipePage]).
 * Идёт только на адрес, который вставил человек; страница не сохраняется.
 */
open class RecipeFetcher {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    open suspend fun fetch(link: String): RecipePage.Page = withContext(Dispatchers.IO) {
        val url = normalize(link) ?: throw RecipeLinkException("Это не похоже на ссылку. Скопируйте адрес страницы рецепта целиком.")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android) Porcia")
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "ru,en;q=0.8")
            .build()
        val html = try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw RecipeLinkException("Сайт не отдал страницу (код ${r.code}). Проверьте ссылку.")
                val source = r.body.source()
                source.request(MAX_BYTES)
                source.buffer.readUtf8(minOf(source.buffer.size, MAX_BYTES))
            }
        } catch (e: RecipeLinkException) {
            throw e
        } catch (e: IOException) {
            throw RecipeLinkException("Не получилось открыть страницу — проверьте интернет.", e)
        }
        RecipePage.parse(html)
            ?: throw RecipeLinkException("На странице не нашли список ингредиентов. Добавьте их вручную или попробуйте другой сайт.")
    }

    companion object {
        private const val MAX_BYTES = 4L * 1024 * 1024

        /** Ссылка из буфера часто приходит с текстом вокруг: «Смотри рецепт https://…». */
        fun normalize(text: String): String? {
            val raw = Regex("https?://\\S+").find(text)?.value
                ?: text.trim().takeIf { it.contains('.') && !it.contains(' ') }?.let { "https://$it" }
                ?: return null
            return raw.trimEnd('.', ',', ')', '»', '"').toHttpUrlOrNull()?.toString()
        }
    }
}
