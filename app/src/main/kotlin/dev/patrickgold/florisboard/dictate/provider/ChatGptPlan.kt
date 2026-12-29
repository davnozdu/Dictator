package dev.patrickgold.florisboard.dictate.provider

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.*
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Sign in with ChatGPT for open-source apps. Only text edits use the plan. */
internal object ChatGptPlan : LlmProvider {
    private const val ISSUER = "https://auth.openai.com"
    private const val REGISTER = "dynamic_agent_client"
    private const val TOKEN = "$ISSUER/api/accounts/oauth/token"
    private const val API = PlanResponses.RESOURCE
    private val lock = Mutex()
    private lateinit var app: Context
    fun init(context: Context) { app = context.applicationContext }
    private val storage by lazy { PlanSession(app) }
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(60, TimeUnit.SECONDS).build()
    }
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun secret() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
    private fun now() = System.currentTimeMillis() / 1000

    private fun json(url: String, vararg fields: Pair<String, String>): JSONObject {
        val req = Request.Builder().url(url)
        if (fields.isNotEmpty()) req.post(FormBody.Builder().apply {
            fields.forEach { (name, value) -> add(name, value) }
        }.build())
        return http.newCall(req.build()).execute().use {
            if (!it.isSuccessful) throw Failure(it.code)
            JSONObject(it.body.string().ifBlank { "{}" })
        }
    }

    class Failure(val status: Int) : Exception("ChatGPT HTTP $status")

    private fun endpoint(name: String): String {
        val discovery = json("$ISSUER/.well-known/openid-configuration")
        check(discovery.getString("issuer").trimEnd('/') == ISSUER)
        return discovery.getString(name).also { check(it.startsWith("$ISSUER/")) }
    }

    private fun verify(jwt: String, client: String, nonce: String): JSONObject {
        val parts = jwt.split('.')
        require(parts.size == 3)
        fun decode(s: String) = Base64.getUrlDecoder().decode(s)
        val header = JSONObject(decode(parts[0]).decodeToString())
        require(header.getString("alg") == "RS256")
        val keys = json(endpoint("jwks_uri")).getJSONArray("keys")
        val key = (0 until keys.length()).map { keys.getJSONObject(it) }.first {
            it.optString("kid") == header.getString("kid") && it.optString("kty") == "RSA"
        }
        val spec = RSAPublicKeySpec(BigInteger(1, decode(key.getString("n"))), BigInteger(1, decode(key.getString("e"))))
        val valid = Signature.getInstance("SHA256withRSA").run {
            initVerify(KeyFactory.getInstance("RSA").generatePublic(spec))
            update((parts[0] + "." + parts[1]).encodeToByteArray())
            verify(decode(parts[2]))
        }
        require(valid)
        val claims = JSONObject(decode(parts[1]).decodeToString())
        val aud = claims.get("aud")
        require(aud == client || aud is JSONArray && (0 until aud.length()).any { aud.optString(it) == client })
        require(claims.optString("azp", client) == client)
        require(claims.getString("iss").trimEnd('/') == ISSUER && claims.getLong("exp") > now())
        require(claims.getString("nonce") == nonce && claims.getString("sub").isNotBlank())
        return claims
    }

    /** Ignore unrelated requests (including favicon probes); never echo a code into the page. */
    private suspend fun callback(server: ServerSocket, state: String): Uri {
        server.soTimeout = 500
        while (true) {
            currentCoroutineContext().ensureActive()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                it.soTimeout = 2000
                val path = try {
                    val input = it.getInputStream().buffered()
                    val line = StringBuilder()
                    while (line.length < 16384) {
                        val ch = input.read()
                        if (ch < 0 || ch == 10) break
                        line.append(ch.toChar())
                    }
                    line.toString().substringAfter("GET ", "").substringBefore(' ')
                } catch (_: java.io.IOException) { "" }
                val uri = Uri.parse("http://127.0.0.1$path")
                val valid = path.startsWith("/auth/callback?") && uri.getQueryParameter("state") == state
                val status = if (valid) "200 OK" else "400 Bad Request"
                runCatching {
                    it.getOutputStream().write(("HTTP/1.1 $status\r\nCache-Control: no-store\r\n" +
                        "Content-Type: text/plain; charset=utf-8\r\nConnection: close\r\n\r\nReturn to Dictator.").encodeToByteArray())
                }
                if (valid) return uri
            }
        }
    }

    private fun saveTokens(session: JSONObject, result: JSONObject) {
        val scope = result.optString("scope", session.optString("scope"))
        if (PlanResponses.SCOPE !in scope.split(' ')) throw Failure(403)
        val access = result.getString("access_token")
        val refresh = result.optString("refresh_token", session.optString("refresh"))
        require(access.isNotBlank() && refresh.isNotBlank())
        session.put("scope", scope).put("access", access).put("refresh", refresh)
            .put("expires", now() + result.getLong("expires_in"))
        storage.save(session)
    }

    suspend fun account(): String? = withContext(Dispatchers.IO) {
        lock.withLock { storage.load().takeIf { it.has("refresh") }?.getString("email") }
    }

    suspend fun signIn(context: Context): Boolean = withContext(Dispatchers.IO) {
        val session = lock.withLock {
            storage.load().apply {
                if (!has("host")) {
                    put("host", "urn:uuid:" + UUID.randomUUID())
                    storage.save(this)
                }
            }
        }
        val saved = session.optString("client", REGISTER)
        val verifier = secret()
        val state = secret()
        val nonce = secret()
        val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val redirect = "http://127.0.0.1:${listener.localPort}/auth/callback"
        val answer = listener.use {
            val url = Uri.parse("$ISSUER/api/accounts/authorize").buildUpon()
                .appendQueryParameter("client_id", saved)
                .appendQueryParameter("ext_agent_host_id", session.getString("host"))
                .appendQueryParameter("redirect_uri", redirect)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", "openid profile email offline_access resource.invoke ${PlanResponses.SCOPE}")
                .appendQueryParameter("resource", API)
                .appendQueryParameter("state", state)
                .appendQueryParameter("nonce", nonce)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("code_challenge", encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
            if (saved == REGISTER) url.appendQueryParameter("agent_name_hint", "Dictator")
            withContext(Dispatchers.Main) { context.startActivity(Intent(Intent.ACTION_VIEW, url.build())) }
            withTimeout(600_000L) { callback(listener, state) }
        }
        if (answer.getQueryParameter("error") != null) throw Failure(403)
        val client = answer.getQueryParameter("client_id") ?: saved
        require(client.isNotBlank() && client != REGISTER && (saved == REGISTER || client == saved))
        val result = json(TOKEN, "grant_type" to "authorization_code", "client_id" to client,
            "code" to requireNotNull(answer.getQueryParameter("code")), "code_verifier" to verifier,
            "redirect_uri" to redirect, "resource" to API)
        val claims = verify(result.getString("id_token"), client, nonce)
        val sub = claims.getString("sub")
        require(session.optString("sub", sub) == sub)
        val first = !session.has("sub")
        session.put("client", client).put("sub", sub).put("email", claims.optString("email", "ChatGPT"))
        currentCoroutineContext().ensureActive()
        lock.withLock { saveTokens(session, result) }
        first
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        lock.withLock {
            val s = storage.load()
            val revoked = runCatching {
                json(endpoint("revocation_endpoint"), "token" to s.getString("refresh"),
                    "token_type_hint" to "refresh_token", "client_id" to s.getString("client"))
            }.isSuccess
            listOf("access", "refresh", "email", "expires", "scope").forEach { s.remove(it) }
            storage.save(s)
            revoked
        }
    }

    private suspend fun token(rejected: String? = null): String = lock.withLock {
        val s = storage.load()
        if (!s.has("refresh")) throw Failure(401)
        if (s.optLong("expires") <= now() + 90 || s.optString("access") == rejected) {
            val result = json(TOKEN, "grant_type" to "refresh_token", "client_id" to s.getString("client"),
                "refresh_token" to s.getString("refresh"), "resource" to API)
            saveTokens(s, result)
        }
        s.getString("access")
    }

    private suspend fun <T> request(path: String, body: String?, read: (ResponseBody) -> T): T = withContext(Dispatchers.IO) {
        var access = token()
        for (attempt in 0..1) {
            val req = Request.Builder().url("$API/$path").header("Authorization", "Bearer $access")
            if (body != null) req.post(body.toRequestBody("application/json".toMediaType()))
            http.newCall(req.build()).execute().use {
                if (it.isSuccessful) return@withContext read(it.body)
                if (it.code != 401 || attempt != 0) throw Failure(it.code)
            }
            access = token(access)
        }
        throw Failure(401)
    }

    suspend fun catalog() = request("models", null) { PlanResponses.catalog(it.string()) }
    override suspend fun listModels() = catalog().map { ModelInfo(it.slug, it.name) }

    override suspend fun complete(request: ChatRequest): ChatResult = try {
        request("responses", PlanResponses.body(request)) { body ->
            body.charStream().buffered().useLines(PlanResponses::read)
        }
    } catch (e: Failure) {
        val kind = when (e.status) {
            429 -> DictateApiException.Kind.QUOTA_EXCEEDED
            404 -> DictateApiException.Kind.MODEL_UNAVAILABLE
            else -> DictateApiException.Kind.UNKNOWN
        }
        throw DictateApiException(kind, "ChatGPT · HTTP ${e.status}", httpStatus = e.status)
    }
}
