package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// One file per month. Written by hand so the format on disk is easy to read and stays stable.

private const val FORMAT = 1
private val json = Json { prettyPrint = true }

private fun obj(vararg fields: Pair<String, JsonElement?>) =
    JsonObject(fields.mapNotNull { (k, v) -> v?.let { k to it } }.toMap())

private fun s(v: String) = JsonPrimitive(v)
private fun n(v: Number) = JsonPrimitive(v)

fun Month.toJson(): String = json.encodeToString(
    JsonElement.serializer(),
    obj(
        "format" to n(FORMAT),
        "month" to s(ym.toString()),
        "groups" to JsonArray(groups.map { g ->
            obj(
                "id" to s(g.id),
                "name" to s(g.name),
                "income" to if (g.isIncome) JsonPrimitive(true) else null,
                "lines" to JsonArray(g.lines.map { l ->
                    obj(
                        "id" to s(l.id),
                        "name" to s(l.name),
                        "planned" to n(l.planned),
                        "dueDay" to l.dueDay?.let(::n),
                        "remind" to if (l.remind) JsonPrimitive(true) else null,
                        "fund" to if (l.isFund) JsonPrimitive(true) else null,
                        "goal" to if (l.goal != 0L) n(l.goal) else null,
                        "startBalance" to if (l.startBalance != 0L) n(l.startBalance) else null,
                        "debt" to if (l.isDebt) JsonPrimitive(true) else null,
                        "debtStart" to l.debtStart?.let(::n),
                        "debtMinimum" to l.debtMinimum?.let(::n),
                        "debtRate" to if (l.debtRate != 0L) n(l.debtRate) else null,
                    )
                }),
            )
        }),
        "transactions" to JsonArray(txs.map { t ->
            obj(
                "id" to s(t.id),
                "date" to s(t.date.toString()),
                "payee" to s(t.payee),
                "amount" to n(t.amount),
                "splits" to JsonArray(t.splits.map { obj("line" to s(it.lineId), "amount" to n(it.amount)) }),
                "note" to if (t.note.isNotEmpty()) s(t.note) else null,
                "importKey" to t.importKey?.let(::s),
            )
        }),
        "ignored" to if (ignoredKeys.isEmpty()) null else JsonArray(ignoredKeys.map(::s)),
    ),
)

private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.need(key: String) = requireNotNull(str(key)) { "missing $key" }
private fun JsonObject.cents(key: String) = this[key]?.jsonPrimitive?.longOrNull ?: 0L
private fun JsonObject.flag(key: String) = this[key]?.jsonPrimitive?.booleanOrNull ?: false
private fun JsonObject.items(key: String) = this[key]?.jsonArray?.map { it.jsonObject }.orEmpty()

fun monthFromJson(text: String): Month {
    val root = json.parseToJsonElement(text).jsonObject
    val format = root["format"]?.jsonPrimitive?.intOrNull ?: FORMAT
    require(format <= FORMAT) { "saved by a newer version" }
    return Month(
        ym = YearMonth.parse(root.need("month")),
        groups = root.items("groups").map { g ->
            Group(
                id = g.need("id"),
                name = g.need("name"),
                isIncome = g.flag("income"),
                lines = g.items("lines").map { l ->
                    Line(
                        id = l.need("id"),
                        name = l.need("name"),
                        planned = l.cents("planned"),
                        dueDay = l["dueDay"]?.jsonPrimitive?.intOrNull,
                        remind = l.flag("remind"),
                        isFund = l.flag("fund"),
                        goal = l.cents("goal"),
                        startBalance = l.cents("startBalance"),
                        isDebt = l.flag("debt"),
                        debtStart = l["debtStart"]?.jsonPrimitive?.longOrNull,
                        debtMinimum = l["debtMinimum"]?.jsonPrimitive?.longOrNull,
                        debtRate = l.cents("debtRate"),
                    )
                },
            )
        },
        txs = root.items("transactions").map { t ->
            Tx(
                id = t.need("id"),
                date = LocalDate.parse(t.need("date")),
                payee = t.need("payee"),
                amount = t.cents("amount"),
                splits = t.items("splits").map { Split(it.need("line"), it.cents("amount")) },
                note = t.str("note").orEmpty(),
                importKey = t.str("importKey"),
            )
        },
        ignoredKeys = root["ignored"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty(),
    )
}
