package io.github.maaasu.astralRecord.feature.item.repository

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryOperationSnapshotParser
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance
import io.github.maaasu.astralRecord.infrastructure.util.ApiRequestUtil
import java.io.IOException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** 聖典の編集を、再送可能な操作IDでAPIに確定させます。 */
class NexusScriptureRepository(private val items: ItemRepository = ItemRepository()) {
    fun mutate(operationId: UUID, accountId: UUID, scripture: UUID, action: String, book: UUID,
               returnInventoryId: UUID?, returnSlotIndex: Int?): Result {
        val path = "/api/equipment/nexus-operations"
        val body = JsonObject().apply {
            addProperty("operationId", operationId.toString())
            addProperty("accountId", accountId.toString())
            addProperty("equipmentInstanceId", scripture.toString())
            addProperty("operationType", action)
            addProperty("bookInstanceId", book.toString())
            returnInventoryId?.let { addProperty("returnInventoryId", it.toString()) }
            returnSlotIndex?.let { addProperty("returnSlotIndex", it) }
        }
        val request = ApiRequestUtil.buildRequestBuilder(path)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        val response = ApiRequestUtil.sharedClient().send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() == 409) return Result("OPERATION_CONFLICT", null, emptyList(), null)
        if (response.statusCode() != 200) {
            throw IOException("Nexus operation returned HTTP ${response.statusCode()}")
        }
        val row = JsonParser.parseString(response.body()).asJsonObject
        require(row.get("operationId").asString.equals(operationId.toString(), ignoreCase = true))
        val result = row.get("result").asString
        if (result != "SUCCESS") return Result(result, null, emptyList(), null)
        val equipment = if (row.get("targetAvailable").asBoolean) {
            items.parseEquipmentInstance(row.getAsJsonObject("equipment"))
        } else null
        val entries = row.getAsJsonArray("affectedInventoryEntryIds").map { UUID.fromString(it.asString) }
        val snapshot = requireNotNull(InventoryOperationSnapshotParser.parse(row.get("inventorySnapshot")))
        require(equipment == null || (equipment.accountId.equals(accountId.toString(), ignoreCase = true)
            && equipment.equipmentInstanceId.equals(scripture.toString(), ignoreCase = true)))
        require(snapshot.covers(accountId, entries))
        return Result(result, equipment, entries, snapshot)
    }

    data class Result(
        val code: String,
        val equipment: EquipmentInstance?,
        val affectedEntries: List<UUID>,
        val inventory: InventoryOperationSnapshot?,
    )
}
