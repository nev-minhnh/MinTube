package com.hhst.youtubelite.data.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * MediaServiceCore v1.0.1 accepts only the response envelopes YouTube really sends. These helpers
 * wrap the short fixtures written for v1.0.0 (`{"contents":[...]}`) in those envelopes, so the
 * tests keep checking the app's own logic.
 */
internal object WebFixtures {
    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

    /** Search: results in sectionListRenderer > itemSectionRenderer, filter groups in the filter dialog. */
    fun search(body: String): String {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return body
        val contents = root["contents"] as? JsonArray ?: return body
        val (groups, items) = contents.partition { (it as? JsonObject)?.containsKey("searchFilterGroupRenderer") == true }
        val list = linkedMapOf<String, JsonElement>(
            "contents" to JsonArray(listOf(obj("itemSectionRenderer" to obj("contents" to JsonArray(items))))))
        if (groups.isNotEmpty()) list["subMenu"] = obj("searchSubMenuRenderer" to obj("button" to obj("buttonRenderer" to
            obj("command" to obj("openPopupAction" to obj("popup" to obj("searchFilterOptionsDialogRenderer" to
                obj("groups" to JsonArray(groups))))))))))
        return JsonObject(root + ("contents" to obj("sectionListRenderer" to JsonObject(list)))).toString()
    }
}
