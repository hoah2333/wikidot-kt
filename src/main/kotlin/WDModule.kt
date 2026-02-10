@file:Suppress("unused")

package com.backroomer.wikidotlib

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Serializable data class QuickModulePages(@SerialName("unix_name") val unixName: String, val title: String)

class WDModule(baseUrl: String) {
  val post = WDMethod(baseUrl)
  val baseSiteName: String = baseUrl.split("//")[1].split(".")[0]

  suspend fun pageActionPost(params: Map<String, Comparable<*>>, event: String): JsonObject =
    post.ajaxPost(mapOf("action" to "WikiPageAction", "event" to event) + params, "Empty")

  /**
   * 登录 Wikidot 账号
   *
   * @param username 用户名
   * @param password 密码
   */
  suspend fun login(username: String, password: String) = post.login(username, password)

  /** 登出 Wikidot 账号 */
  fun logout() = post.logout()

  /**
   * 检查是否已登录
   *
   * @return true: 已登录 false: 未登录
   */
  fun isLoggedIn(): Boolean = post.isLoggedIn()

  /**
   * 利用 ListPages 模块获取页面列表
   * - 详见 https://www.wikidot.com/doc-modules:listpages-module
   *
   * @param params ListPages 参数
   * @return ListPages 返回值
   */
  suspend fun getListPages(params: Map<String, Comparable<*>>): JsonObject =
    post.ajaxPost(params, "list/ListPagesModule")

  /**
   * 获取页面 HTML 源代码
   *
   * @param page 页面名称
   * @param norender 是否不渲染文章内容
   * @return 页面渲染完毕后的 HTML 源代码
   */
  suspend fun getPageSource(page: String, norender: Boolean = false): String = post.getPageSource(page, norender)

  /**
   * 利用 Crom API 按照 URL 获取页面标签
   *
   * @param page 页面名称
   * @param siteName 站点名称，默认为提供的 baseUrl 的站点名称
   * @return 页面标签列表
   */
  suspend fun getTags(page: String, siteName: String = baseSiteName): List<String> {
    val gqlQueryString: String =
      $$"""
      query tagQuery($url: URL!) {
        page(url: $url) {
          url
          wikidotInfo {
            tags
          }
        }
      }
      """
        .trimIndent()
    val baseUrl = "http://$siteName.wikidot.com/$page"
    val gqlResult: JsonObject? = post.cromApiRequest(gqlQueryString, mapOf("url" to baseUrl))
    return if (gqlResult?.get("page")?.jsonObject?.get("wikidotInfo").let { it !is JsonNull }) {
      gqlResult?.get("page")?.jsonObject["wikidotInfo"]?.jsonObject["tags"]?.jsonArray?.map { it.jsonPrimitive.content }
        ?: emptyList()
    } else {
      val pageTag: JsonObject = post.ajaxPost(mapOf("pageId" to post.getPageId(page)), "pagetags/PageTagsModule")
      if (pageTag["status"]?.jsonPrimitive?.contentOrNull == "no_page") {
        throw Exception("页面不存在")
      }
      val tagDom: Document = Jsoup.parse(pageTag["body"]?.jsonPrimitive?.contentOrNull ?: "")
      val tagValue: String = tagDom.selectFirst("input#page-tags-input")?.attr("value") ?: ""

      tagValue.split(" ").filter { it.isNotEmpty() }
    }
  }

  /**
   * 编辑页面标签
   *
   * @param tags 标签列表
   * @param page 页面名称
   */
  suspend fun editTags(tags: List<String>, page: String): JsonObject =
    pageActionPost(mapOf("tags" to tags.joinToString(" "), "pageId" to post.getPageId(page)), "saveTags")

  /**
   * 重命名页面
   *
   * @param page 页面名称
   * @param newPage 新页面名称
   */
  suspend fun renamePage(page: String, newPage: String): JsonObject =
    pageActionPost(mapOf("new_name" to newPage, "page_id" to post.getPageId(page)), "renamePage")

  /**
   * 删除页面
   *
   * @param page 页面名称
   */
  suspend fun deletePage(page: String): JsonObject =
    pageActionPost(mapOf("page_id" to post.getPageId(page)), "deletePage")

  /**
   * 搜索页面
   *
   * @param siteId 站点 ID
   * @param query 搜索关键词
   * @return 搜索结果
   */
  suspend fun searchPage(siteId: Int, query: String): List<QuickModulePages> {
    val searchResult: JsonObject = post.quickGet(mapOf("s" to siteId, "q" to query), "PageLookupQModule")
    return searchResult["pages"]?.jsonArray?.map { Json.decodeFromJsonElement<QuickModulePages>(it) } ?: emptyList()
  }

  /**
   * 利用 Crom API 按照 URL 查询页面是否存在
   *
   * @param siteName 站点名称
   * @param query 搜索关键词
   * @return 页面是否存在
   */
  suspend fun isPageExists(siteName: String, query: String): Boolean {
    val gqlQueryString: String =
      $$"""
      query titleQuery($url: URL!) {
        page(url: $url) {
          url
          wikidotInfo {
            title
          }
        }
      }
      """
        .trimIndent()
    val baseUrl = "http://$siteName.wikidot.com/$query"
    val gqlResult: JsonObject? = post.cromApiRequest(gqlQueryString, mapOf("url" to baseUrl))
    val wikidotInfo: JsonElement? = gqlResult?.get("page")?.jsonObject["wikidotInfo"]
    return wikidotInfo.let { it !is JsonNull }
  }

  /**
   * 利用 ListPages 查询页面是否存在
   *
   * @param name 页面名称，包含 category
   * @returns 页面是否存在
   */
  suspend fun isPageExistsByListpages(name: String, category: String = "_default"): Boolean {
    val listpagesResult: JsonObject =
      getListPages(mapOf("category" to category, "name" to name, "module_body" to "%%fullname%%"))
    return listpagesResult["body"]?.jsonPrimitive?.contentOrNull?.contains(name) ?: false
  }

  /**
   * 获取申请书列表
   *
   * @returns 申请书列表
   */
  suspend fun getApplicationList(): List<Map<String, String>> {
    val appList: JsonObject = post.ajaxPost(emptyMap(), "managesite/ManageSiteMembersApplicationsModule")
    if (appList["body"]?.jsonPrimitive?.contentOrNull?.contains(Regex("""/common--images/404_homer\.png""")) ?: false) {
      throw NoRetryException("用户未登录或不是本维基的管理员")
    }

    val appListDom: Document = Jsoup.parse(appList["body"]?.jsonPrimitive?.contentOrNull ?: "")
    val userList: List<Map<String, String>> =
      appListDom.selectFirst(".page-header ~ h3")?.map {
        val userLink: Element? = it.selectFirst(".printuser a:nth-of-type(2)")
        mapOf(
          "userId" to
            Regex("""WIKIDOT\.page\.listeners\.userInfo\((\d+)\)""").find(userLink?.attr("onclick") ?: "").toString(),
          "userName" to (userLink?.text() ?: ""),
        )
      } ?: emptyList()

    val appContentList: List<Map<String, String>> =
      appListDom.selectFirst(".page-header ~ .form tr:nth-of-type(1) " + "td:nth-of-type(2)")?.map {
        mapOf("content" to it.text().trimIndent())
      } ?: emptyList()

    return userList.map { it + appContentList[userList.indexOf(it)] }
  }

  enum class ApplicationType(val type: String) {
    ACCEPT("accept"),
    DECLINE("decline"),
  }

  /**
   * 处理申请书
   *
   * @param userId 用户 ID
   * @param type "accept" 接受申请，"decline" 拒绝申请
   */
  suspend fun handleApplication(userId: Int, type: ApplicationType): JsonObject {
    return post.ajaxPost(
      mapOf(
        "action" to "ManageSiteMembershipAction",
        "event" to "acceptApplication",
        "user_id" to userId,
        "text" to "",
        "type" to type.type,
      ),
      "Empty",
    )
  }
}