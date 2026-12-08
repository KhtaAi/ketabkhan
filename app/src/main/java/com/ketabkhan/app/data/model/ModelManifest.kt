package com.ketabkhan.app.data.model

import org.json.JSONArray
import org.json.JSONObject

enum class ModelValidationStatus(val persianLabel: String) {
  VALID("معتبر"),
  INVALID("نامعتبر"),
}

enum class ModelImportSource(val persianLabel: String) {
  FOLDER("پوشهٔ دستگاه"),
  ZIP("فایل فشرده (ZIP)"),
  HUGGING_FACE("هاگینگ‌فیس"),
}

data class ModelVoiceAsset(
  val id: String,
  val displayName: String,
  val relativePath: String,
  val fileSizeBytes: Long,
)

data class ModelManifest(
  val id: String,
  val displayName: String,
  val rootDirPath: String,
  val weightsRelativePath: String,
  val tokenizerRelativePath: String,
  val configRelativePath: String,
  val phononRelativePath: String? = null,
  val checkpointRelativePath: String? = null,
  val totalSizeBytes: Long,
  val voices: List<ModelVoiceAsset>,
  val importedAtMillis: Long,
  val validationStatus: ModelValidationStatus = ModelValidationStatus.VALID,
  val validationMessage: String? = null,
  val importSource: ModelImportSource = ModelImportSource.FOLDER,
  val licenseAcceptedAtMillis: Long? = null,
  val sourceRepoId: String? = null,
  val sourceRevision: String? = null,
)

data class ModelsIndexSnapshot(
  val activeModelId: String?,
  val licenseAccepted: Boolean,
  val licenseAcceptedAtMillis: Long?,
  val models: List<ModelManifest>,
)

object ModelManifestJson {

  private const val SCHEMA_VERSION = 1

  fun toJson(manifest: ModelManifest): JSONObject {
    val voicesArray = JSONArray()
    for (voice in manifest.voices) {
      voicesArray.put(
        JSONObject().apply {
          put("id", voice.id)
          put("displayName", voice.displayName)
          put("relativePath", voice.relativePath)
          put("fileSizeBytes", voice.fileSizeBytes)
        }
      )
    }

    return JSONObject().apply {
      put("schemaVersion", SCHEMA_VERSION)
      put("id", manifest.id)
      put("displayName", manifest.displayName)
      put("rootDirPath", manifest.rootDirPath)
      put("weightsRelativePath", manifest.weightsRelativePath)
      put("tokenizerRelativePath", manifest.tokenizerRelativePath)
      put("configRelativePath", manifest.configRelativePath)
      put("phononRelativePath", manifest.phononRelativePath ?: JSONObject.NULL)
      put("checkpointRelativePath", manifest.checkpointRelativePath ?: JSONObject.NULL)
      put("totalSizeBytes", manifest.totalSizeBytes)
      put("voices", voicesArray)
      put("importedAtMillis", manifest.importedAtMillis)
      put("validationStatus", manifest.validationStatus.name)
      put("validationMessage", manifest.validationMessage ?: JSONObject.NULL)
      put("importSource", manifest.importSource.name)
      put("licenseAcceptedAtMillis", manifest.licenseAcceptedAtMillis ?: JSONObject.NULL)
      put("sourceRepoId", manifest.sourceRepoId ?: JSONObject.NULL)
      put("sourceRevision", manifest.sourceRevision ?: JSONObject.NULL)
    }
  }

  fun fromJson(obj: JSONObject): ModelManifest {
    val voicesArray = obj.optJSONArray("voices") ?: JSONArray()
    val voices = buildList(voicesArray.length()) {
      for (i in 0 until voicesArray.length()) {
        val v = voicesArray.getJSONObject(i)
        add(
          ModelVoiceAsset(
            id = v.getString("id"),
            displayName = v.getString("displayName"),
            relativePath = v.getString("relativePath"),
            fileSizeBytes = v.optLong("fileSizeBytes", 0L),
          )
        )
      }
    }

    val statusName = obj.optString("validationStatus", ModelValidationStatus.VALID.name)
    val status = runCatching { ModelValidationStatus.valueOf(statusName) }
      .getOrDefault(ModelValidationStatus.VALID)

    val sourceName = obj.optString("importSource", ModelImportSource.FOLDER.name)
    val source = runCatching { ModelImportSource.valueOf(sourceName) }
      .getOrDefault(ModelImportSource.FOLDER)

    val phononRel = obj.optString("phononRelativePath")
      .takeIf { it.isNotBlank() && it != "null" }
    val checkpointRel = obj.optString("checkpointRelativePath")
      .takeIf { it.isNotBlank() && it != "null" }
    val valMsg = obj.optString("validationMessage")
      .takeIf { it.isNotBlank() && it != "null" }
    val acceptedAt = if (obj.has("licenseAcceptedAtMillis") && !obj.isNull("licenseAcceptedAtMillis")) {
      obj.optLong("licenseAcceptedAtMillis").takeIf { it > 0L }
    } else {
      null
    }
    val sourceRepoId = obj.optString("sourceRepoId")
      .takeIf { it.isNotBlank() && it != "null" }
    val sourceRevision = obj.optString("sourceRevision")
      .takeIf { it.isNotBlank() && it != "null" }

    return ModelManifest(
      id = obj.getString("id"),
      displayName = obj.getString("displayName"),
      rootDirPath = obj.getString("rootDirPath"),
      weightsRelativePath = obj.getString("weightsRelativePath"),
      tokenizerRelativePath = obj.getString("tokenizerRelativePath"),
      configRelativePath = obj.getString("configRelativePath"),
      phononRelativePath = phononRel,
      checkpointRelativePath = checkpointRel,
      totalSizeBytes = obj.optLong("totalSizeBytes", 0L),
      voices = voices,
      importedAtMillis = obj.optLong("importedAtMillis", 0L),
      validationStatus = status,
      validationMessage = valMsg,
      importSource = source,
      licenseAcceptedAtMillis = acceptedAt,
      sourceRepoId = sourceRepoId,
      sourceRevision = sourceRevision,
    )
  }

  fun indexToJson(snapshot: ModelsIndexSnapshot): JSONObject {
    val modelsArray = JSONArray()
    for (model in snapshot.models) {
      modelsArray.put(toJson(model))
    }
    return JSONObject().apply {
      put("schemaVersion", SCHEMA_VERSION)
      put("activeModelId", snapshot.activeModelId ?: JSONObject.NULL)
      put("licenseAccepted", snapshot.licenseAccepted)
      put("licenseAcceptedAtMillis", snapshot.licenseAcceptedAtMillis ?: JSONObject.NULL)
      put("models", modelsArray)
    }
  }

  fun indexFromJson(obj: JSONObject): ModelsIndexSnapshot {
    val activeId = obj.optString("activeModelId")
      .takeIf { it.isNotBlank() && it != "null" }
    val licenseAccepted = obj.optBoolean("licenseAccepted", false)
    val licenseAcceptedAt = if (obj.has("licenseAcceptedAtMillis") && !obj.isNull("licenseAcceptedAtMillis")) {
      obj.optLong("licenseAcceptedAtMillis").takeIf { it > 0L }
    } else {
      null
    }
    val modelsArray = obj.optJSONArray("models") ?: JSONArray()
    val models = buildList(modelsArray.length()) {
      for (i in 0 until modelsArray.length()) {
        add(fromJson(modelsArray.getJSONObject(i)))
      }
    }
    return ModelsIndexSnapshot(
      activeModelId = activeId,
      licenseAccepted = licenseAccepted,
      licenseAcceptedAtMillis = licenseAcceptedAt,
      models = models,
    )
  }
}
