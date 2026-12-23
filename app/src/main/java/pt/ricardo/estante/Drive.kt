package pt.ricardo.estante

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Ligação SÓ DE LEITURA à pasta Books do Google Drive.
 *
 * Um pequeno Google Apps Script na conta do Ricardo lista a pasta e entrega um token
 * com o âmbito drive.readonly. Com esse token, a app só faz pedidos GET para descarregar.
 * Não há em lado nenhum desta app código que altere, mova ou apague ficheiros no Drive,
 * e o próprio token não o permitiria.
 */
object Drive {
    data class RemoteFile(val id: String, val name: String, val size: Long, val path: String) {
        val ext get() = name.substringAfterLast('.', "").lowercase()
    }

    data class ScanResult(val files: Int, val added: Int, val joined: Int, val ignored: Int, val renamed: Int = 0, val moved: Int = 0)

    /** Pasta que guarda tudo o que é da app no Drive: O meu disco/Apps/Estante-app. */
    private const val APP_FOLDER = "Estante-app"

    private val ebookExt = setOf("epub", "mobi", "azw", "azw3", "prc", "pdf", "djvu", "cbr", "cbz", "fb2", "txt", "rtf", "doc", "docx", "lit")

    fun script(prefs: Prefs): String = """
// Estante (versão 2): dá à app acesso de LEITURA à pasta de livros do Google Drive.
// O manifesto (appsscript.json) limita-o a "drive.readonly" e "drive.file".
// drive.file só deixa escrever em ficheiros criados por este script (as conversões
// de PDF para EPUB, numa pasta própria). Nos teus ficheiros, nada pode ser alterado ou apagado.
const TOKEN = '${prefs.scriptKey}';
const FOLDER_ID = '${prefs.driveFolder}';

// Antes de implementar, escolhe esta função no menu de cima e carrega em Executar,
// para dares autorização de leitura ao Drive.
function autorizar() {
  Logger.log('Pasta: ' + DriveApp.getFolderById(FOLDER_ID).getName());
}

function doGet(e) {
  if (!e || !e.parameter || e.parameter.k !== TOKEN) return out({ ok: false, error: 'chave errada' });
  try {
    if (e.parameter.a === 'list') return out({ ok: true, v: 2, files: listar() });
    if (e.parameter.a === 'token') return out({ ok: true, token: ScriptApp.getOAuthToken(), folder: FOLDER_ID });
    if (e.parameter.a === 'folder') return out({ ok: true, folder: pastaConvertidos() });
    return out({ ok: false, error: 'pedido desconhecido' });
  } catch (err) {
    return out({ ok: false, error: String(err) });
  }
}

function listar() {
  const res = [];
  function walk(folder, path) {
    const files = folder.getFiles();
    while (files.hasNext()) {
      const f = files.next();
      res.push({ id: f.getId(), name: f.getName(), size: f.getSize(), path: path });
    }
    const subs = folder.getFolders();
    while (subs.hasNext()) {
      const d = subs.next();
      walk(d, path ? path + '/' + d.getName() : d.getName());
    }
  }
  walk(DriveApp.getFolderById(FOLDER_ID), '');
  const conv = PropertiesService.getScriptProperties().getProperty('CONV');
  if (conv) { try { walk(DriveApp.getFolderById(conv), 'Convertidos pela Estante'); } catch (err) {} }
  return res;
}

// Pasta onde ficam as conversões de PDF para EPUB. É criada pelo script em Apps/Estante-app
// (ou na raiz do Drive, se essa pasta não existir). Depois de criada, pode ser mudada de sítio.
function pastaConvertidos() {
  const props = PropertiesService.getScriptProperties();
  const id = props.getProperty('CONV');
  if (id) { try { Drive.Files.get(id); return id; } catch (err) {} }
  const meta = { name: 'Estante - convertidos', mimeType: 'application/vnd.google-apps.folder' };
  let f = null;
  try {
    const q = "name = '$APP_FOLDER' and mimeType = 'application/vnd.google-apps.folder' and trashed = false";
    const casa = Drive.Files.list({ q: q, fields: 'files(id)' }).files;
    if (casa && casa.length) f = Drive.Files.create(Object.assign({ parents: [casa[0].id] }, meta));
  } catch (err) {}
  if (!f) f = Drive.Files.create(meta);
  props.setProperty('CONV', f.id);
  return f.id;
}

function out(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
""".trimStart()

    val manifest = """
{
  "timeZone": "Europe/Lisbon",
  "runtimeVersion": "V8",
  "exceptionLogging": "STACKDRIVER",
  "dependencies": {
    "enabledAdvancedServices": [
      { "userSymbol": "Drive", "serviceId": "drive", "version": "v3" }
    ]
  },
  "oauthScopes": [
    "https://www.googleapis.com/auth/drive.readonly",
    "https://www.googleapis.com/auth/drive.file"
  ],
  "webapp": {
    "executeAs": "USER_DEPLOYING",
    "access": "ANYONE_ANONYMOUS"
  }
}
""".trim()

    private fun get(url: String, auth: String? = null): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000; readTimeout = 120_000
            instanceFollowRedirects = true
            auth?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        val code = c.responseCode
        val body = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code >= 400) throw IllegalStateException("O servidor respondeu $code")
        return body
    }

    private fun call(prefs: Prefs, action: String): JSONObject {
        val url = prefs.scriptUrl
        if (!url.startsWith("https://")) throw IllegalStateException("Falta o endereço do script")
        val sep = if ('?' in url) '&' else '?'
        val body = get("$url${sep}a=$action&k=${URLEncoder.encode(prefs.scriptKey, "UTF-8")}")
        val o = try { JSONObject(body) } catch (_: Exception) {
            throw IllegalStateException("O script não respondeu como esperado. Confirma que está implementado como aplicação Web, com acesso a qualquer pessoa.")
        }
        if (!o.optBoolean("ok")) throw IllegalStateException("Script: " + o.optString("error"))
        return o
    }

    private var token: String? = null
    private var tokenAt = 0L

    private fun token(prefs: Prefs): String {
        val t = token
        if (t != null && System.currentTimeMillis() - tokenAt < 40 * 60_000) return t
        val nt = call(prefs, "token").getString("token")
        token = nt; tokenAt = System.currentTimeMillis()
        return nt
    }

    suspend fun list(prefs: Prefs): List<RemoteFile> = withContext(Dispatchers.IO) {
        val a = call(prefs, "list").getJSONArray("files")
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            RemoteFile(it.getString("id"), it.getString("name"), it.optLong("size"), it.optString("path"))
        }
    }

    /**
     * Junta os ficheiros do Drive à estante. Livros que já existem (pelo título e autor) ganham o ficheiro.
     * Os outros entram como livros novos em formato e-book. Ficheiros já conhecidos não são repetidos,
     * nem os de livros que foram tirados da estante. Se um ficheiro conhecido mudou de nome, o livro acompanha
     * (ver followName).
     */
    /** reader: os livros digitais novos ficam "por ler" para este leitor. */
    fun merge(remote: List<RemoteFile>, reader: String = ""): ScanResult = synchronized(Library) { mergeLocked(remote, reader) }

    private fun mergeLocked(remote: List<RemoteFile>, reader: String): ScanResult {
        val books = Library.all.value.toMutableList()
        val now = System.currentTimeMillis()
        val renamed = followNames(books, remote, now)
        val known = books.flatMap { b -> b.files.map { it.id } }.toHashSet()
        val ids = books.mapTo(HashSet()) { it.id }
        fun newId(fileId: String) = bookId(fileId).takeIf { ids.add(it) } ?: UUID.randomUUID().toString()
        val audio = Audiobooks.merge(books, remote, reader, now, ::newId)
        val moved = followFolders(books, now)
        val byKey = HashMap<String, Int>()
        val byMain = HashMap<String, Int>()   // título sem subtítulo, só para livros que já estavam na estante
        books.forEachIndexed { i, b ->
            if (b.deleted || b.hasAudio) return@forEachIndexed
            byKey.putIfAbsent(normKey(b.title, b.author), i)
            mainKey(b.title, b.author)?.let { byMain.putIfAbsent(it, i) }
        }
        var added = audio.added; var joined = audio.joined; var ignored = 0
        remote.forEach { rf ->
            if (rf.id in known || rf.ext in Audiobooks.exts) return@forEach
            if (rf.ext !in ebookExt) { ignored++; return@forEach }
            val (title, author) = Ebooks.parseName(rf.name)
            val ef = EFile(rf.id, rf.name, rf.size, rf.ext, rf.path)
            val key = normKey(title, author)
            val idx = byKey[key] ?: mainKey(title, author)?.let { byMain[it] }
            if (idx != null) {
                val b = books[idx]
                books[idx] = b.copy(files = b.files + ef, updated = now)
                joined++
            } else {
                // O id vem do ficheiro: se os dois telemóveis o encontrarem ao mesmo tempo, a sincronização vê um só livro
                val b = Book(
                    id = newId(rf.id),
                    title = title, author = author, format = Fmt.EBOOK, owned = true,
                    files = listOf(ef), added = today(), updated = now,
                    states = if (reader.isNotBlank()) mapOf(reader to RState(status = St.TO_READ, updated = now)) else emptyMap()
                )
                books.add(b); byKey[key] = books.size - 1
                added++
            }
            known.add(rf.id)
        }
        if (added + joined > 0 || books != Library.all.value) Library.replaceAll(books)
        return ScanResult(remote.size, added, joined, ignored, renamed + audio.renamed, moved)
    }

    private fun bookId(fileId: String) = UUID.nameUUIDFromBytes("drive:$fileId".toByteArray()).toString()

    /** Actualiza os livros cujos ficheiros mudaram de nome no Drive. Devolve quantos mudaram de título ou autor. */
    private fun followNames(books: MutableList<Book>, remote: List<RemoteFile>, now: Long): Int {
        val byId = remote.associateBy { it.id }
        var n = 0
        books.forEachIndexed { i, old ->
            if (old.deleted || old.hasAudio) return@forEachIndexed     // os audiolivros seguem o nome da pasta (Audiobooks)
            var b = old
            old.files.forEach { f ->
                val rf = byId[f.id]
                if (rf == null) return@forEach
                if (rf.name != f.name) b = followName(b, f, rf)
                else if (rf.path != f.path) b = b.copy(files = b.files.map { if (it.id == f.id) it.copy(path = rf.path) else it })
            }
            if (b == old) return@forEachIndexed
            if (b.title != old.title || b.author != old.author) {
                n++
                if (!b.catManual) {
                    val c = Classify.classify(b)
                    b = b.copy(category = c.category, tags = if (b.tagsManual) b.tags else (c.tags + b.tags).distinct().take(5))
                }
                if (b.cover == "-") b = b.copy(cover = "")   // com o nome novo, vale a pena voltar a procurar a capa
            }
            books[i] = b.copy(updated = now)
        }
        return n
    }

    /** A categoria acompanha a pasta do livro na Books, menos quando foi escolhida à mão. Devolve quantos mudaram. */
    private fun followFolders(books: MutableList<Book>, now: Long): Int {
        var n = 0
        books.forEachIndexed { i, b ->
            if (b.deleted || b.catManual) return@forEachIndexed
            val c = Classify.folderCategory(b) ?: return@forEachIndexed
            if (c == b.category) return@forEachIndexed
            if (b.category.isNotBlank()) n++      // sem categoria é porque acabou de entrar
            books[i] = b.copy(category = c, updated = now)
        }
        return n
    }

    /**
     * O título e o autor só acompanham o ficheiro se ainda forem os que a app tirou do nome antigo.
     * Se forem outros (corrigidos à mão, do Goodreads, do código de barras), ficam, e isso fica assente
     * para as mudanças de nome seguintes. Capa, progresso, notas e citações não são tocados.
     */
    private fun followName(b: Book, f: EFile, rf: RemoteFile): Book {
        val files = b.files.map { if (it.id == f.id) it.copy(name = rf.name, path = rf.path) else it }
        val (oldTitle, oldAuthor) = Ebooks.parseName(f.name)
        val (newTitle, newAuthor) = Ebooks.parseName(rf.name)
        val fromFile = b.format == Fmt.EBOOK && b.goodreadsId.isBlank()
        val keepTitle = b.titleManual || !fromFile || b.title != oldTitle
        val keepAuthor = b.authorManual || !fromFile || b.author != oldAuthor
        return b.copy(
            files = files,
            title = if (keepTitle || newTitle.isBlank()) b.title else newTitle,
            // Um nome novo sem autor não apaga o que já se sabia, a não ser que esse "autor" fosse afinal o título
            author = if (keepAuthor || (newAuthor.isBlank() && b.author != newTitle)) b.author else newAuthor,
            titleManual = keepTitle, authorManual = keepAuthor
        )
    }

    // ---------- Procura automática, ao abrir a app ----------

    private const val SCAN_EVERY = 10 * 60_000L
    private val autoLock = Mutex()
    private var lastAuto = 0L

    /** Mensagem para mostrar quando a procura automática encontra novidades. */
    val news = MutableStateFlow<String?>(null)

    /**
     * Lê a pasta dos livros sem ser preciso carregar em nada. Corre depois de uma sincronização bem sucedida,
     * para nunca escrever por cima de alterações do outro telemóvel. Entre idas e vindas à app, espera 10 minutos.
     * Falha em silêncio (sem internet, por exemplo): o botão em Mais continua a dizer o que correu mal.
     */
    suspend fun autoScan(c: Context) {
        val prefs = Prefs(c)
        if (!prefs.scriptUrl.startsWith("https://") || !autoLock.tryLock()) return
        try {
            val t = android.os.SystemClock.elapsedRealtime()
            if (lastAuto > 0 && t - lastAuto < SCAN_EVERY) return
            val files = list(prefs)
            val before = Library.all.value
            // Os livros da pasta são do Ricardo: ficam "por ler" para ele, seja qual for o telemóvel que os encontra
            val r = withContext(Dispatchers.Default) { merge(files, "ricardo") }
            lastAuto = t
            prefs.lastDriveScan = System.currentTimeMillis()
            if (r.added + r.joined + r.renamed + r.moved > 0) news.value = summary(r)
            // Sincroniza também mudanças que não dão mensagem (um ficheiro que só mudou de sítio, por exemplo)
            if (Library.all.value !== before) Sync.run(c)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            autoLock.unlock()
        }
    }

    fun summary(r: ScanResult): String {
        fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"
        return "Do Drive: " + listOfNotNull(
            r.added.takeIf { it > 0 }?.let { n(it, "livro novo", "livros novos") },
            r.joined.takeIf { it > 0 }?.let { n(it, "ficheiro junto a um livro que já tinhas", "ficheiros juntos a livros que já tinhas") },
            r.renamed.takeIf { it > 0 }?.let { n(it, "nome actualizado", "nomes actualizados") },
            r.moved.takeIf { it > 0 }?.let { n(it, "categoria actualizada", "categorias actualizadas") }
        ).joinToString(", ") + "."
    }

    /** Título sem subtítulo ("Divergent Mind: Thriving…" → "Divergent Mind"), excepto em volumes de séries. */
    private fun mainKey(title: String, author: String): String? {
        if (author.isBlank()) return null
        val cut = Regex("""\s*(:|\s-\s|\()""").find(title) ?: return null
        val main = title.substring(0, cut.range.first).trim()
        val rest = title.substring(cut.range.first)
        if (main.length < 6 || Regex("""(?i)(vol|livro|book|parte|part|tomo|#|\d)""").containsMatchIn(rest)) return null
        return normKey(main, author)
    }

    /**
     * Guarda no Drive um EPUB convertido, na pasta "Estante - convertidos" (Apps/Estante-app) criada pelo script.
     * É um ficheiro NOVO: o PDF original não é tocado. Devolve o id do ficheiro criado.
     */
    suspend fun upload(prefs: Prefs, file: File, name: String): String = withContext(Dispatchers.IO) {
        val folder = try { call(prefs, "folder").getString("folder") } catch (e: Exception) {
            throw IllegalStateException("Para guardar no Drive, o script tem de ser actualizado (versão 2). Vê em Mais › Livros digitais.")
        }
        token = null
        val t = token(prefs)
        val boundary = "estante" + System.currentTimeMillis()
        val meta = JSONObject().put("name", name).put("mimeType", "application/epub+zip")
            .put("parents", org.json.JSONArray().put(folder)).toString()
        val c = (URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"   // criar um ficheiro novo, nunca alterar um existente
            doOutput = true
            connectTimeout = 20_000; readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $t")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        c.outputStream.use { o ->
            o.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/epub+zip\r\n\r\n".toByteArray())
            file.inputStream().use { it.copyTo(o) }
            o.write("\r\n--$boundary--\r\n".toByteArray())
        }
        val code = c.responseCode
        val body = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code == 403) throw IllegalStateException("O Google recusou guardar. Confirma que o manifesto do script tem a linha drive.file e que voltaste a autorizar.")
        if (code >= 400) throw IllegalStateException("O Drive respondeu $code ao guardar")
        JSONObject(body).getString("id")
    }

    /** O id da primeira pasta com este nome, esteja onde estiver no Drive, ou null. */
    private fun findFolder(t: String, name: String): String? {
        val q = URLEncoder.encode("name = '$name' and mimeType = 'application/vnd.google-apps.folder' and trashed = false", "UTF-8")
        val c = (URL("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $t"); connectTimeout = 20_000; readTimeout = 30_000
        }
        if (c.responseCode !in 200..299) return null
        val a = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("files")
        return if (a != null && a.length() > 0) a.getJSONObject(0).getString("id") else null
    }

    /** Pede ao Drive uma pasta nova, dentro de [parent] ou na raiz. A resposta fica por ler. */
    private fun createFolder(t: String, name: String, parent: String?): HttpURLConnection {
        val meta = JSONObject().put("name", name).put("mimeType", "application/vnd.google-apps.folder")
        if (parent != null) meta.put("parents", org.json.JSONArray().put(parent))
        return (URL("https://www.googleapis.com/drive/v3/files?fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Authorization", "Bearer $t")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 20_000; readTimeout = 30_000
        }.also { c -> c.outputStream.use { it.write(meta.toString().toByteArray()) } }
    }

    /**
     * Pasta "Estante - capas" no Drive, em Apps/Estante-app. É procurada pelo nome e guardada pelo id,
     * por isso pode mudar de sítio. Se não existir, a app cria-a (a autorização drive.file só a deixa
     * mexer no que ela criou). Se o Drive não deixar criar dentro de Estante-app, fica na raiz.
     */
    private fun coversFolder(prefs: Prefs, t: String): String {
        prefs.coversFolder.takeIf { it.isNotBlank() }?.let { return it }
        findFolder(t, "Estante - capas")?.let { prefs.coversFolder = it; return it }
        val home = findFolder(t, APP_FOLDER)
        var c = createFolder(t, "Estante - capas", home)
        if (home != null && c.responseCode in listOf(403, 404)) c = createFolder(t, "Estante - capas", null)
        if (c.responseCode >= 400) throw IllegalStateException("O Drive não deixou criar a pasta das capas (${c.responseCode})")
        return JSONObject(c.inputStream.bufferedReader().readText()).getString("id").also { prefs.coversFolder = it }
    }

    /** Guarda uma capa (JPEG) como ficheiro NOVO na pasta das capas. Devolve o id. */
    suspend fun uploadCover(prefs: Prefs, file: File, name: String): String = withContext(Dispatchers.IO) {
        val t = token(prefs)
        val folder = coversFolder(prefs, t)
        val boundary = "estante" + System.currentTimeMillis()
        val meta = JSONObject().put("name", name).put("mimeType", "image/jpeg")
            .put("parents", org.json.JSONArray().put(folder)).toString()
        val c = (URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"   // sempre um ficheiro novo
            doOutput = true
            connectTimeout = 20_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $t")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        c.outputStream.use { o ->
            o.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray())
            file.inputStream().use { it.copyTo(o) }
            o.write("\r\n--$boundary--\r\n".toByteArray())
        }
        val code = c.responseCode
        if (code == 404) prefs.coversFolder = ""          // a pasta foi apagada: cria-se outra da próxima vez
        if (code == 401) token = null
        if (code >= 400) throw IllegalStateException("O Drive respondeu $code ao guardar a capa")
        JSONObject(c.inputStream.bufferedReader().readText()).getString("id")
    }

    // ---------- Sincronização pelo Drive ----------
    // Um ficheiro "Estante - sincronizacao.json" em Apps/Estante-app, criado pela app.
    // É procurado pelo nome e guardado pelo id, por isso pode mudar de sítio.
    // Os dois telemóveis usam o mesmo script (a mesma conta), por isso vêem o mesmo ficheiro.
    private const val SYNC_NAME = "Estante - sincronizacao.json"

    private fun syncId(prefs: Prefs, t: String): String? {
        prefs.syncDriveId.takeIf { it.isNotBlank() }?.let { return it }
        val q = URLEncoder.encode("name = '$SYNC_NAME' and trashed = false", "UTF-8")
        val c = (URL("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)&orderBy=modifiedTime%20desc").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $t"); connectTimeout = 20_000; readTimeout = 30_000
        }
        if (c.responseCode == 401) { token = null; throw IllegalStateException("O Drive pediu nova autorização. Tenta outra vez.") }
        if (c.responseCode !in 200..299) throw IllegalStateException("O Drive respondeu ${c.responseCode}")
        val a = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("files")
        return if (a != null && a.length() > 0) a.getJSONObject(0).getString("id").also { prefs.syncDriveId = it } else null
    }

    /** O conteúdo do ficheiro de sincronização, ou "" se ainda não existir. */
    suspend fun syncRead(prefs: Prefs): String = withContext(Dispatchers.IO) {
        val t = token(prefs)
        val id = syncId(prefs, t) ?: return@withContext ""
        val c = (URL("https://www.googleapis.com/drive/v3/files/$id?alt=media").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $t"); connectTimeout = 20_000; readTimeout = 60_000
        }
        if (c.responseCode == 404) { prefs.syncDriveId = ""; return@withContext "" }
        if (c.responseCode == 401) token = null
        if (c.responseCode !in 200..299) throw IllegalStateException("O Drive respondeu ${c.responseCode}")
        c.inputStream.bufferedReader().readText()
    }

    /** Cria o ficheiro de sincronização dentro de [parent] ou na raiz. A resposta fica por ler. */
    private fun createSync(t: String, bytes: ByteArray, parent: String?): HttpURLConnection {
        val boundary = "estante" + System.currentTimeMillis()
        val meta = JSONObject().put("name", SYNC_NAME).put("mimeType", "application/json")
        if (parent != null) meta.put("parents", org.json.JSONArray().put(parent))
        return (URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 20_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $t"); setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }.also { conn ->
            conn.outputStream.use { o ->
                o.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n".toByteArray())
                o.write(bytes)
                o.write("\r\n--$boundary--\r\n".toByteArray())
            }
        }
    }

    /** Grava o ficheiro de sincronização (cria-o da primeira vez). Só mexe neste ficheiro. */
    suspend fun syncWrite(prefs: Prefs, text: String) = withContext(Dispatchers.IO) {
        val t = token(prefs)
        val id = syncId(prefs, t)
        val bytes = text.toByteArray()
        val c = if (id != null) {
            (URL("https://www.googleapis.com/upload/drive/v3/files/$id?uploadType=media").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; setRequestProperty("X-HTTP-Method-Override", "PATCH")
                doOutput = true; connectTimeout = 20_000; readTimeout = 60_000
                setRequestProperty("Authorization", "Bearer $t"); setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }.also { conn -> conn.outputStream.use { it.write(bytes) } }
        } else {
            val home = findFolder(t, APP_FOLDER)
            val first = createSync(t, bytes, home)
            if (home != null && first.responseCode in listOf(403, 404)) createSync(t, bytes, null) else first
        }
        if (c.responseCode == 401) token = null
        if (c.responseCode == 404) prefs.syncDriveId = ""
        if (c.responseCode !in 200..299) throw IllegalStateException("O Drive respondeu ${c.responseCode} ao gravar")
        if (id == null) prefs.syncDriveId = JSONObject(c.inputStream.bufferedReader().readText()).getString("id")
    }

    /** Descarrega uma capa guardada no Drive (só leitura). */
    suspend fun downloadCover(prefs: Prefs, id: String, dest: File) = withContext(Dispatchers.IO) {
        val t = token(prefs)
        val c = (URL("https://www.googleapis.com/drive/v3/files/$id?alt=media").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $t")
        }
        if (c.responseCode == 401) token = null
        if (c.responseCode >= 400) throw IllegalStateException("O Drive respondeu ${c.responseCode}")
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        c.inputStream.use { i -> part.outputStream().use { i.copyTo(it) } }
        part.renameTo(dest)
    }

    /** Descarrega um ficheiro (só leitura no Drive) para o destino, com progresso de 0 a 1. */
    suspend fun download(prefs: Prefs, f: EFile, dest: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (f.id.startsWith("local_")) throw IllegalStateException("Esta conversão só existe no telemóvel onde foi feita.")
        val t = token(prefs)
        val c = (URL("https://www.googleapis.com/drive/v3/files/${f.id}?alt=media").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000; readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $t")
        }
        val code = c.responseCode
        if (code == 401) { token = null; throw IllegalStateException("A autorização expirou. Tenta outra vez.") }
        if (code == 403) throw IllegalStateException("O Google recusou o download. No script, confirma que colaste o manifesto (appsscript.json), que liga o serviço Drive.")
        if (code >= 400) throw IllegalStateException("O Drive respondeu $code")
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        val total = if (f.size > 0) f.size else c.contentLengthLong
        c.inputStream.use { i ->
            part.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L; var last = 0L
                while (true) {
                    val r = i.read(buf)
                    if (r < 0) break
                    o.write(buf, 0, r); done += r
                    if (total > 0 && done - last > 256 * 1024) { last = done; progress((done.toFloat() / total).coerceIn(0f, 1f)) }
                }
            }
        }
        part.renameTo(dest)
        progress(1f)
    }
}

/**
 * Onde ficam as cópias locais dos livros digitais: no cartão SD, se houver,
 * dentro da pasta da própria app. Só se apaga o que está dentro dessa pasta.
 */
object Shelf {
    fun root(c: Context): File {
        val dirs = c.getExternalFilesDirs(null).filterNotNull()
        val sd = dirs.firstOrNull { d ->
            runCatching { Environment.isExternalStorageRemovable(d) && Environment.getExternalStorageState(d) == Environment.MEDIA_MOUNTED }.getOrDefault(false)
        }
        return File(sd ?: dirs.firstOrNull() ?: c.filesDir, "livros")
    }

    fun onSdCard(c: Context): Boolean {
        val r = root(c).parentFile ?: return false
        return runCatching { Environment.isExternalStorageRemovable(r) }.getOrDefault(false)
    }

    fun file(c: Context, f: EFile) = File(root(c), "${f.id}.${f.ext}")
    fun prepared(c: Context, f: EFile) = File(root(c), "${f.id}_ler")

    fun has(c: Context, f: EFile) = file(c, f).exists()

    /** O melhor ficheiro para ler: EPUB, depois MOBI, depois PDF, depois o resto. */
    fun best(b: Book): EFile? = b.files.minByOrNull {
        when (it.ext) { "epub" -> 0; "mobi", "azw3", "azw", "prc" -> 1; "pdf" -> 2; "txt" -> 3; else -> 9 }
    }

    fun canRead(f: EFile) = f.ext in Ebooks.readable

    fun bytesFor(c: Context, b: Book): Long = b.files.sumOf { f ->
        val a = file(c, f); val p = prepared(c, f)
        (if (a.exists()) a.length() else 0L) + (if (p.exists()) p.walk().filter { it.isFile }.sumOf { it.length() } else 0L)
    }

    /** Tira do telemóvel a cópia local. Nunca toca no Google Drive. */
    fun remove(c: Context, b: Book) {
        val root = root(c).canonicalPath
        b.files.forEach { f ->
            listOf(file(c, f), prepared(c, f), File(root(c), "${f.id}.${f.ext}.part")).forEach { x ->
                if (x.exists() && x.canonicalPath.startsWith(root)) x.deleteRecursively()
            }
        }
    }

    fun used(c: Context): Long = root(c).takeIf { it.exists() }?.walk()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun removeAll(c: Context) {
        val r = root(c)
        if (r.exists() && r.name == "livros") r.deleteRecursively()
    }
}

fun megas(b: Long): String = when {
    b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.1f MB".format(b / 1e6)
    else -> "${(b / 1000).coerceAtLeast(1)} KB"
}
