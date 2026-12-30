package app.revanced.patches.reddit.customclients.sync.syncforreddit.comments

import app.revanced.com.android.tools.smali.dexlib2.mutable.MutableMethod
import app.revanced.patcher.extensions.addInstructions
import app.revanced.patcher.patch.PatchException
import app.revanced.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val COMMENT_REQUEST = "Ly8/e;"

private const val NETWORK = "Lcom/android/volley/NetworkResponse;"

private const val RESPONSE = "Lcom/android/volley/Response;"

private const val HELPER = "patch_normalizeCommentResponse"

private const val ERRORS_MARKER = "\"errors\": []"

private const val STRING_UTILS = "Lorg/apache/commons/lang3/StringUtils;"

private val ReferenceInstruction.methodReference: MethodReference?
    get() = reference as? MethodReference

private fun MutableMethod.stringLiterals(): List<String?> =
    implementation?.instructions?.map { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? StringReference)?.string
    } ?: emptyList()

/**
 * Sync's comment parser only accepts a response that contains the literal `"errors": []`.
 * Reddit can create the comment and answer with a bare comment object, `errors: null`, or a
 * different JSON spacing. Sync then shows "Error submitting comment" with "No error returned",
 * and a retry creates the comment again.
 */
@Suppress("unused")
val fixCommentSubmitResponsePatch = bytecodePatch(
    name = "Fix comment submit response",
    description = "Treats successful comment responses without the literal empty errors marker as accepted.",
) {
    compatibleWith(
        "com.laurencedawson.reddit_sync",
        "com.laurencedawson.reddit_sync.pro",
        "com.laurencedawson.reddit_sync.dev",
    )

    apply {
        val commentRequest = classDefs.getOrReplaceMutable(
            classDefs.firstOrNull { it.type == COMMENT_REQUEST }
                ?: throw PatchException("No $COMMENT_REQUEST"),
        )

        val parseResponse = commentRequest.methods.firstOrNull {
            it.name == "parseNetworkResponse" &&
                it.parameterTypes == listOf(NETWORK) &&
                it.returnType == RESPONSE
        } ?: throw PatchException("No parseNetworkResponse in $COMMENT_REQUEST")

        val literals = parseResponse.stringLiterals()
        val containsErrorsMarker = calls(parseResponse, STRING_UTILS, "contains")
        if (ERRORS_MARKER !in literals ||
            "No error returned" !in literals ||
            "things" !in literals ||
            "json" !in literals ||
            "data" !in literals ||
            !containsErrorsMarker ||
            parseResponse.implementation?.registerCount?.let { it > 0 && it - 1 <= 255 } != true
        ) {
            throw PatchException("Unsupported parseNetworkResponse in $COMMENT_REQUEST")
        }

        if (commentRequest.methods.any { it.name == HELPER }) {
            throw PatchException("Comment submit response fix is already installed.")
        }

        val helper = MutableMethod(
            ImmutableMethod(
                commentRequest.type,
                HELPER,
                listOf(ImmutableMethodParameter(NETWORK, null, null)),
                NETWORK,
                AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
                emptySet(),
                emptySet(),
                null,
            ),
        )
        val implementation = MutableMethodImplementation(16)
        helper.implementation = implementation

        helper.addInstructions(
            """
                move-object v0, p0
                if-nez v0, :response
                return-object v0
                :response
                iget-object v1, v0, $NETWORK->data:[B
                if-nez v1, :data
                return-object v0
                :data
                new-instance v2, Ljava/lang/String;
                invoke-direct {v2, v1}, Ljava/lang/String;-><init>([B)V
                const-string v3, "\"errors\": []"
                invoke-static {v2, v3}, ${STRING_UTILS}->contains(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Z
                move-result v3
                if-eqz v3, :parse
                return-object v0
                :parse
                new-instance v3, Lorg/json/JSONObject;
                invoke-direct {v3, v2}, Lorg/json/JSONObject;-><init>(Ljava/lang/String;)V
                const-string v4, "json"
                invoke-virtual {v3, v4}, Lorg/json/JSONObject;->optJSONObject(Ljava/lang/String;)Lorg/json/JSONObject;
                move-result-object v4
                if-eqz v4, :bare
                const-string v5, "errors"
                invoke-virtual {v4, v5}, Lorg/json/JSONObject;->optJSONArray(Ljava/lang/String;)Lorg/json/JSONArray;
                move-result-object v5
                if-eqz v5, :envelope_data
                invoke-virtual {v5}, Lorg/json/JSONArray;->length()I
                move-result v6
                if-lez v6, :envelope_data
                return-object v0
                :envelope_data
                const-string v5, "data"
                invoke-virtual {v4, v5}, Lorg/json/JSONObject;->optJSONObject(Ljava/lang/String;)Lorg/json/JSONObject;
                move-result-object v5
                if-eqz v5, :envelope_none
                invoke-virtual {v5}, Lorg/json/JSONObject;->toString()Ljava/lang/String;
                move-result-object v14
                new-instance v8, Ljava/lang/StringBuilder;
                invoke-direct {v8}, Ljava/lang/StringBuilder;-><init>()V
                const-string v9, "{\"json\": {\"errors\": [], \"data\": "
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v8, v14}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                const-string v9, "}}"
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v8}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v5
                goto :wrap
                :envelope_none
                return-object v0
                :bare
                const-string v5, "kind"
                invoke-virtual {v3, v5}, Lorg/json/JSONObject;->optString(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v5
                invoke-virtual {v5}, Ljava/lang/String;->isEmpty()Z
                move-result v6
                if-nez v6, :bare_name
                const-string v5, "data"
                invoke-virtual {v3, v5}, Lorg/json/JSONObject;->optJSONObject(Ljava/lang/String;)Lorg/json/JSONObject;
                move-result-object v5
                if-eqz v5, :bare_bad
                invoke-virtual {v3}, Lorg/json/JSONObject;->toString()Ljava/lang/String;
                move-result-object v14
                goto :bare_body
                :bare_name
                const-string v5, "name"
                invoke-virtual {v3, v5}, Lorg/json/JSONObject;->optString(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v5
                const-string v6, "t1_"
                invoke-virtual {v5, v6}, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
                move-result v5
                if-eqz v5, :bare_id
                goto :bare_wrap
                :bare_id
                const-string v5, "id"
                invoke-virtual {v3, v5}, Lorg/json/JSONObject;->has(Ljava/lang/String;)Z
                move-result v5
                if-eqz v5, :bare_bad
                const-string v5, "body"
                invoke-virtual {v3, v5}, Lorg/json/JSONObject;->has(Ljava/lang/String;)Z
                move-result v5
                if-eqz v5, :bare_bad
                :bare_wrap
                new-instance v8, Ljava/lang/StringBuilder;
                invoke-direct {v8}, Ljava/lang/StringBuilder;-><init>()V
                const-string v9, "{\"kind\": \"t1\", \"data\": "
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v3}, Lorg/json/JSONObject;->toString()Ljava/lang/String;
                move-result-object v5
                invoke-virtual {v8, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                const-string v9, "}"
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v8}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v14
                :bare_body
                new-instance v8, Ljava/lang/StringBuilder;
                invoke-direct {v8}, Ljava/lang/StringBuilder;-><init>()V
                const-string v9, "{\"json\": {\"errors\": [], \"data\": {\"things\": ["
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v8, v14}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                const-string v9, "]}}}"
                invoke-virtual {v8, v9}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
                invoke-virtual {v8}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
                move-result-object v5
                :wrap
                invoke-virtual {v5}, Ljava/lang/String;->getBytes()[B
                move-result-object v9
                new-instance v7, $NETWORK
                iget v8, v0, $NETWORK->statusCode:I
                iget-boolean v10, v0, $NETWORK->notModified:Z
                iget-wide v11, v0, $NETWORK->networkTimeMs:J
                iget-object v13, v0, $NETWORK->allHeaders:Ljava/util/List;
                invoke-direct/range {v7 .. v13}, $NETWORK-><init>(I[BZJLjava/util/List;)V
                move-object v0, v7
                return-object v0
                :bare_bad
                return-object v0
                :handler
                move-exception v6
                return-object v0
            """.trimIndent(),
        )

        val instructions = implementation.instructions
        val tryStart = instructions.indexOfFirst { instruction ->
            instruction.opcode == Opcode.NEW_INSTANCE &&
                (instruction as? ReferenceInstruction)?.reference?.toString() == "Lorg/json/JSONObject;"
        }
        val handlerIndex = instructions.indexOfFirst { it.opcode == Opcode.MOVE_EXCEPTION }
        if (tryStart < 0 || handlerIndex <= tryStart) {
            throw PatchException("Could not find the comment response helper labels.")
        }

        implementation.addCatch(
            "Ljava/lang/Exception;",
            implementation.newLabelForIndex(tryStart),
            implementation.newLabelForIndex(handlerIndex),
            implementation.newLabelForIndex(handlerIndex),
        )
        commentRequest.methods.add(helper)

        // The helper parses the original response and returns it untouched when nothing needs changing.
        // Inserting at the start keeps Wallaby's image-comment hook working in either patch order.
        val responseRegister = parseResponse.implementation!!.registerCount - 1
        parseResponse.addInstructions(
            0,
            """
                invoke-static/range {v$responseRegister .. v$responseRegister}, ${commentRequest.type}->$HELPER($NETWORK)$NETWORK
                move-result-object v0
                move-object/from16 v$responseRegister, v0
            """.trimIndent(),
        )
    }
}

private fun calls(method: MutableMethod, owner: String, name: String): Boolean =
    method.implementation?.instructions?.any { instruction ->
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        reference?.definingClass == owner && reference.name == name
    } == true
