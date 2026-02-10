package com.backroomer.wikidotlib

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.techouse.qskotlin.encode as qsEncode
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

internal val logger: KLogger = KotlinLogging.logger {}
internal val client: HttpClient = HttpClient {
  install(ContentNegotiation) {
    json(
      Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
      },
      contentType = ContentType.Text.Plain,
    )

    json(
      Json {
        isLenient = true
        prettyPrint = true
      }
    )
  }
}

internal class NoRetryException(message: String) : Exception(message)

internal class RequestTooOftenException(message: String) : Exception(message)

@Serializable data class CromApiRequest(val query: String, val variables: Map<String, String>)

class WDMethod(val baseUrl: String) {
  private var cookie: String = ""
  private val ajaxPath: String = "$baseUrl/ajax-module-connector.php"
  private val quickPath: String = "$baseUrl/quickmodule.php"
  private val baseSiteName: String = baseUrl.split("//")[1].split(".")[0]

  private fun generateToken(): String = Random.hashCode().toString(16).lowercase()

  private fun errorInfo(message: String, error: Exception): Unit = logger.error { "$message: $error" }

  private fun header(token: String = generateToken()): Map<String, String> =
    mapOf(
      "User-Agent" to
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36",
      "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
      "Cookie" to "$cookie wikidot_token7=$token;",
      "Origin" to baseUrl,
      "Referer" to "BRBot.aic",
    )

  private suspend fun <T> retry(retryCount: Int = 0, fn: suspend () -> T): T {
    try {
      return fn()
    } catch (e: NoRetryException) {
      throw e
    } catch (e: Exception) {
      if (retryCount >= 60) throw e
      delay(1000L * (retryCount + 1)) //      return retry(retryCount + 1, fn)
      throw e
    }
  }

  suspend fun login(username: String, password: String) = retry {
    try {
      val token7: String = generateToken()
      val response: HttpResponse =
        client.post("https://www.wikidot.com/default--flow/login__LoginPopupScreen") {
          headers { header(token7).forEach { (k: String, v: String) -> append(k, v) } }
          setBody(
            qsEncode(
              mapOf(
                "callbackIndex" to 0,
                "wikidot_token7" to token7,
                "login" to username,
                "password" to password,
                "action" to "Login2Action",
                "event" to "login",
              )
            )
          )
        }
      if (!response.status.isSuccess()) {
        throw Exception(response.status.toString())
      }
      val loginDom: Document = Jsoup.parse(response.bodyAsText())
      val errorMessage: Element? = loginDom.selectFirst("h2.error")
      if (errorMessage?.text()?.contains("The login and password do not match.") ?: false) {
        throw Exception("用户名或密码错误")
      }
      val setCookie: String? = response.headers["Set-Cookie"]
      if (setCookie != null) {
        val sessionId: String = Regex("WIKIDOT_SESSION_ID(_IE)?=([^;]+)").find(setCookie)?.groupValues[2] ?: ""
        cookie = "${if (sessionId.isNotEmpty()) "WIKIDOT_SESSION_ID=$sessionId;" else ""} wikidot_udsession=1;"
      }
    } catch (error: Exception) {
      errorInfo("登录失败", error)
      throw error
    }
  }

  fun isLoggedIn(): Boolean = cookie.isNotEmpty()

  fun logout() {
    cookie = ""
  }

  suspend fun ajaxPost(params: Map<String, Comparable<*>>, moduleName: String): JsonObject = retry {
    try {
      val token7: String = generateToken()
      val response: HttpResponse =
        client.post(ajaxPath) {
          headers { header(token7).forEach { (k: String, v: String) -> append(k, v) } }
          setBody(
            qsEncode(params + mapOf("moduleName" to moduleName, "callbackIndex" to 0, "wikidot_token7" to token7))
          )
        }
      if (!response.status.isSuccess()) {
        throw Exception(response.status.toString())
      }

      val bodyText: String = response.bodyAsText()

      Json.parseToJsonElement(bodyText).jsonObject
    } catch (error: Exception) {
      errorInfo("Ajax Post 请求失败", error)
      throw error
    }
  }

  suspend fun quickGet(params: Map<String, Comparable<*>>, module: String): JsonObject = retry {
    try {
      val response: HttpResponse =
        client.get(quickPath + "?" + qsEncode((mapOf("module" to module) + params))) {
          headers { header().forEach { (k: String, v: String) -> append(k, v) } }
        }

      if (!response.status.isSuccess()) {
        throw Exception(response.status.toString())
      }

      val bodyText: String = response.bodyAsText()

      Json.parseToJsonElement(bodyText).jsonObject
    } catch (error: Exception) {
      errorInfo("QuickModule Get 请求失败", error)
      throw error
    }
  }

  suspend fun cromApiRequest(gqlQueryString: String, variables: Map<String, String>): JsonObject? = retry {
    try {
      val response: HttpResponse =
        client.post("https://apiv1.crom.avn.sh/graphql") {
          headers { append("Content-Type", "application/json") }
          setBody(CromApiRequest(query = gqlQueryString, variables = variables))
        }

      if (!response.status.isSuccess()) {
        throw Exception(response.status.toString())
      }

      val responseJson: JsonObject = response.body<JsonObject>()
      val data: JsonObject? = responseJson["data"]?.jsonObject
      val errors: JsonArray? = responseJson["errors"]?.jsonArray
      if (errors?.isNotEmpty() ?: false) {
        throw RequestTooOftenException(errors[0].jsonObject["message"]?.jsonPrimitive?.content ?: "")
      }

      data
    } catch (error: RequestTooOftenException) {
      errorInfo("Crom API 请求失败", error)
      delay(3000)
      throw error
    } catch (error: Exception) {
      errorInfo("Crom API 请求失败", error)
      throw error
    }
  }

  suspend fun getPageSource(page: String, norender: Boolean = true): String = retry {
    try {
      val response =
        client.get(
          "${if (page.startsWith("http")) page else "$baseUrl/$page"}${if (norender) "/norender/true" else ""}"
        ) {
          headers { header().forEach { (k: String, v: String) -> append(k, v) } }
        }
      if (!response.status.isSuccess()) {
        throw Exception(response.status.toString())
      }
      response.body<String>()
    } catch (error: Exception) {
      errorInfo("获取页面源代码失败", error)
      throw error
    }
  }

  suspend fun getPageId(page: String, siteName: String = baseSiteName): String {
    val gqlQueryString: String =
      $$"""
      query pageIdQuery($url: URL!) {
        page(url: $url) {
          url
          wikidotInfo {
            wikidotId
          }
        }
      }
      """
        .trimIndent()
    val baseUrl = "http://$siteName.wikidot.com/$page"
    val gqlResult: JsonObject? = cromApiRequest(gqlQueryString, mapOf("url" to baseUrl))
    return if (gqlResult?.get("page")?.jsonObject?.get("wikidotInfo").let { it !is JsonNull }) {
      gqlResult?.get("page")?.jsonObject["wikidotInfo"]?.jsonObject["wikidotId"]?.jsonPrimitive?.toString() ?: "0"
    } else {
      val pageSource: String = getPageSource(page)
      val sourceDom: Element? = Jsoup.parse(pageSource)
      val scriptTag: Node? = sourceDom?.select("head > script")?.first { "WIKIREQUEST" in it.data() }
      val pageIdMatch: String =
        Regex("""WIKIREQUEST\.info\.pageId\s*=\s*(\d+)\s*;""").find(scriptTag?.outerHtml() ?: "")?.groupValues[1] ?: ""

      if (pageIdMatch.isNotEmpty()) {
        pageIdMatch.toString()
      } else {
        "0"
      }
    }
  }
}
