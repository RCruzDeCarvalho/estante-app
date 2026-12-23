package pt.ricardo.estante

import java.text.Normalizer

/**
 * Arruma os livros por categorias e dá-lhes algumas hashtags.
 * Se o livro está numa pasta da Books, a categoria é a pasta. Senão, olha para o autor (muito fiável), depois para palavras do título,
 * das estantes do Goodreads e, se houver, das categorias e da descrição do Google Books.
 * O que o Ricardo ou a Leonor mudarem à mão nunca é desfeito.
 */
object Classify {
    private const val REFERENCE = "Referência e guias práticos"

    /** Até à 4.3 esta categoria chamava-se só "Referência". */
    fun canon(category: String) = if (category == "Referência") REFERENCE else category

    private val number = Regex("^\\s*\\d+\\s*[.)_-]\\s*")
    private val notCategories = setOf("arquivo", "convertidos pela estante", "so neste telemovel")

    /** Pasta de topo numerada, como "08. Poesia e teatro". */
    fun isNumbered(folder: String) = number.containsMatchIn(folder)

    /**
     * A categoria dada pela pasta de topo dentro da Books: "04. Policial e thriller/Agatha Christie" → "Policial e thriller".
     * O número só ordena as pastas. null = na raiz, ou numa pasta que não é categoria (Arquivo, _Para apagar, Audiobooks).
     */
    fun folderCategory(path: String): String? {
        val top = path.substringBefore('/').trim()
        val name = top.replace(number, "").trim()
        if (name.isBlank() || top.startsWith("_") || name.startsWith("_") || fold(name) in notCategories || Audiobooks.isShelf(name)) return null
        return categories.firstOrNull { fold(it) == fold(name) } ?: canon(name)
    }

    fun folderCategory(b: Book): String? = b.files.firstNotNullOfOrNull { f ->
        // Num audiolivro na raiz da Books, a pasta é o próprio livro
        if (f.isAudio && !isNumbered(f.path) && '/' !in Audiobooks.home(f.path)) null else folderCategory(f.path)
    }

    val categories = listOf(
        "Ficção literária", "Clássicos", "Romance histórico", "Fantasia", "Ficção científica",
        "Policial e thriller", "Terror e suspense", "Banda desenhada", "Poesia e teatro", "Mitologia",
        "Infantojuvenil", "Neurodiversidade", "Psicologia e mente", "Desenvolvimento pessoal",
        "Parentalidade e família", "Religião e espiritualidade", "História", "Biografia e memórias",
        "Ciência e natureza", "Filosofia", "Sociedade e política", "Sobrevivência e preparação",
        "Culinária", "Humor", "Arte e viagens", REFERENCE, "Outros"
    )

    /** As da app, mais as nossas (também as que vieram do outro telemóvel), com Outros no fim. */
    fun all(prefs: Prefs): List<String> {
        val base = categories - "Outros"
        val extra = (prefs.customCategories + Library.all.value.filter { !it.deleted }.map { it.category })
            .filter { it.isNotBlank() && it !in categories }.distinct().sortedBy { fold(it) }
        return base + extra + "Outros"
    }

    fun fold(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** Apelido (ou nome) do autor → categoria. */
    private val byAuthor: Map<String, String> = buildMap {
        fun add(cat: String, vararg names: String) { names.forEach { n -> this[n] = cat } }
        add("Fantasia", "martin", "tolkien", "rowling", "scamander", "erikson", "bradley", "anton")
        add("Ficção científica", "asimov", "brin", "vogt", "cixin", "dick", "clarke", "herbert", "heinlein", "bradbury", "constantine", "collins")
        add("Terror e suspense", "king", "blatty", "andrews")
        add("Policial e thriller", "christie", "patterson", "paetro", "hoag", "rubenfeld", "cook", "koomson", "macdonald", "bohjalian", "kostova", "puzo", "navarro")
        add("Clássicos", "saramago", "queiros", "marquez", "kundera", "tolstoi", "tolstoy", "dostoievski", "nabokov", "hemingway",
            "steinbeck", "buck", "fitzgerald", "bronte", "austen", "dinis", "branco", "amado", "melville", "orwell", "woolf",
            "verne", "homero", "esquilo", "euripides", "euripiades", "voltaire", "alighieri", "sartre", "montgomery", "lee", "stevenson",
            "wells", "haggard", "laclos", "nemesio", "icaza", "asturias", "borges", "greene", "kafka", "camus", "pessoa", "eca",
            "erasmus", "saint-exupery", "frank")
        add("Ficção literária", "allende", "eco", "roy", "kingsolver", "lessing", "tamaro", "coelho", "vickers", "gaarder", "suskind",
            "martel", "claudel", "smyth", "wroblewski", "wierzchowski", "couto", "esquivel", "steel", "bevilacqua", "mailer",
            "bach", "nutting", "ventura", "alegre", "mørch", "morch", "wallace", "pires", "rodrigues dos santos", "stilwell")
        add("Romance histórico", "follett", "balsemao", "cadaval", "hierro", "torres", "michael", "sobel", "clavell")
        add("Neurodiversidade", "baron-cohen", "silberman", "schovanec", "robison", "dachez", "castellon", "nerenberg", "jackson",
            "mendes", "angel", "attwood", "henault", "bentley", "mcgrath", "yoshida", "parlane", "shore")
        add("Religião e espiritualidade", "arguello", "barrera", "francis", "benedict", "paul ii", "larranaga", "hahn", "agostinho", "svidercoschi",
            "hippo", "loyola", "rome", "biela", "miriano", "paccini", "stalker", "santiago martin", "penteado", "walsch", "miguel", "allegri", "church", "various")
        add("Desenvolvimento pessoal", "vanderkam", "manson", "elrod", "emmett", "rath", "wiking", "nylund", "kondo", "kondō", "cain",
            "silvia", "pasricha", "davenport", "iovita", "albuquerque", "nicholls", "lowndes", "cury")
        add("Parentalidade e família", "perry", "leach", "sampaio", "chua", "neufeld", "roca", "dias", "purmort")
        add("Psicologia e mente", "sacks", "damasio", "mate", "levine", "jesus", "antunes", "rodrigues")
        add("Ciência e natureza", "sagan", "hawking", "deutsch", "sykes", "manetas", "chevallier", "aas", "hochleitner", "munoz", "oppenheimer", "darwin", "browne")
        add("Humor", "markl")
        add("Filosofia", "platao", "plato", "aristotle", "aristoteles", "nietzsche", "seneca")
        add("Clássicos", "shakespeare", "gold", "fallaci")
        add("Ficção literária", "cardoso", "bizarro", "montemor", "gladstone", "figueira")
        add("Infantojuvenil", "vieira", "anabela pinto", "jackson ian", "livingstone")
        add("Romance histórico", "adalid", "campos", "sousa lima", "michael of greece")
        add("Biografia e memórias", "pearce", "bah", "laporte")
        add("História", "caminha", "ulrich", "macedo de sousa", "stone")
        add("Sociedade e política", "catarina andre")
        add("Ficção literária", "sparks", "lobato de faria", "alves")
        add("Ficção científica", "crichton", "spielberg")
        add("Clássicos", "cervantes", "twain", "torga", "ovidio", "braga")
        add("Filosofia", "popper")
        add("Sociedade e política", "marx", "engels", "waits")
        add("Psicologia e mente", "freud", "canovi")
        add("Terror e suspense", "anson")
        add("Religião e espiritualidade", "newton", "yahya", "rossi", "maome")
        add("Biografia e memórias", "chang")
        add("História", "pemper")
        add("Mitologia", "millington")
        add("Referência", "godwin")
        // Lista larga de autores conhecidos
        add("Clássicos", "dumas", "dickens", "hugo", "balzac", "flaubert", "zola", "proust", "stendhal", "maupassant", "goethe", "hesse",
            "remarque", "joyce", "wilde", "hardy", "conrad", "kipling", "faulkner", "salinger", "kerouac", "huxley", "queiroz", "garrett",
            "camilo", "castelo branco", "dostoevsky", "dostoievsky", "tolstoi", "chekhov", "tchekhov", "gogol", "pushkin", "turgenev",
            "brontë", "eliot", "thackeray", "defoe", "swift", "scott", "salgari", "london", "vonnegut", "bulgakov", "pasternak", "solzhenitsyn",
            "calvino", "pirandello", "buzzati", "lampedusa", "manzoni", "machado de assis", "graciliano", "rosa", "lispector", "drummond")
        add("Ficção literária", "murakami", "correia", "zafon", "zafón", "rushdie", "ishiguro", "mcewan", "atwood", "auster", "franzen", "irving",
            "hosseini", "zusak", "picoult", "moyes", "ferrante", "peixoto", "tavares", "agualusa", "pepetela", "verissimo", "hugo mae",
            "antonio lobo antunes", "lobo antunes antonio", "saramago", "mia couto", "chimamanda", "adichie", "rooney", "backman", "safak", "pamuk")
        add("Policial e thriller", "doyle", "brown", "fleming", "ludlum", "clancy", "forsyth", "carre", "larsson", "nesbo", "nesbø", "mankell",
            "camilleri", "simenon", "highsmith", "chandler", "hammett", "sayers", "deaver", "cussler", "rollins", "reichs", "slaughter",
            "gerritsen", "coben", "grisham", "baldacci", "connelly", "flynn", "hawkins", "dicker", "lackberg", "läckberg", "daniel silva",
            "lee child", "thomas harris", "patricia cornwell", "berry", "rollins", "mcdermid", "french", "tana french", "leon", "donna leon")
        add("Terror e suspense", "stoker", "rice", "cronenberg", "del toro", "koontz", "barker", "straub", "lovecraft", "shelley", "matheson",
            "joe hill", "james herbert", "jackson shirley", "shirley jackson")
        add("Fantasia", "lewis", "pratchett", "gaiman", "jordan", "sanderson", "rothfuss", "abercrombie", "hobb", "feist", "eddings",
            "goodkind", "salvatore", "weis", "hickman", "moorcock", "le guin", "pullman", "funke", "ende", "paolini", "riordan", "meyer",
            "sapkowski", "lynch", "brooks", "terry brooks", "gemmell", "kay", "zimmer bradley", "aventuras fantasticas", "livingstone")
        add("Ficção científica", "frank herbert", "brian herbert", "kevin j. anderson", "card", "scalzi", "simmons", "banks", "reynolds",
            "lem", "sturgeon", "ellison", "gibson", "stephenson", "weir", "vinge", "niven", "pohl", "silverberg", "haldeman", "historias de robos",
            "huxley aldous", "adams", "douglas adams", "wyndham", "zamyatin", "strugatsky", "corey", "leckie", "chiang", "liu")
        add("Infantojuvenil", "perrault", "andersen", "collodi", "grimm", "belli", "dahl", "blyton", "carroll", "barrie", "baum", "kinney",
            "magalhaes", "ana maria magalhaes", "isabel alcada", "sophia de mello", "milne", "white", "lowry", "rodari", "potter beatrix")
        add("Poesia e teatro", "vicente", "camoes", "camões", "lorca", "pessoa fernando", "florbela", "espanca", "sophia", "rilke", "neruda",
            "molière", "moliere", "ibsen", "chekhov teatro", "beckett", "brecht", "racine")
        add("História", "plutarco", "beevor", "history channel", "harari", "diamond", "hobsbawm", "mattoso", "ramos", "saraiva", "herodoto",
            "heródoto", "tucidides", "suetonio", "tacito", "keegan", "kershaw", "shirer", "figes", "montefiore", "frankopan", "mazower")
        add("Biografia e memórias", "guevara", "isaacson", "mandela", "anne frank", "obama michelle", "malala", "ferguson")
        add("Ciência e natureza", "einstein", "feynman", "dawkins", "gould", "attenborough", "goodall", "kaku", "tyson", "greene brian",
            "carroll sean", "rovelli", "mukherjee", "yong", "wohlleben", "sapolsky", "pinker")
        add("Religião e espiritualidade", "trussons", "tolle", "dalai lama", "lewis cs teologia", "chesterton", "merton", "nouwen", "ratzinger",
            "papa francisco", "joao paulo ii", "santa teresa", "teresa de avila", "sao joao da cruz", "francisco de assis")
        add("Psicologia e mente", "kahneman", "frankl", "jung", "goleman", "seligman", "csikszentmihalyi", "peterson", "yalom", "winnicott", "bowlby")
        add("Desenvolvimento pessoal", "covey", "carnegie", "napoleon hill", "robbins", "tracy", "sharma", "clear", "duhigg", "newport", "ferriss", "holiday")
        add("Sociedade e política", "trump", "gladwell", "chomsky", "piketty", "klein", "zizek", "harari sapiens", "orwell ensaio", "berlitz", "fukuyama", "huntington")
        add("Arte e viagens", "fliedl", "parouty", "cornish", "cassidy")
        add("Referência", "boxall", "holland")
        add("Ciência e natureza", "reader's digest", "digest")
        add("Banda desenhada", "arcudi", "nicieza", "cantwell", "nault")
        add("Poesia e teatro", "neruda", "morrison", "poe")
        add("Sobrevivência e preparação", "cobb", "dunton")
        add("Sociedade e política", "kaczynski", "goldhagen", "toye", "frei", "stackelberg", "reed", "letria", "naidoo", "obama", "giuffre", "zachary wagner")
        add("Mitologia", "clayton", "aperlo", "greene liz", "sharman-burke")
        add("História", "gomes", "chagas", "alleau", "phillips", "filipovic", "bin ladin", "ladin")
    }

    private val rules: List<Pair<Regex, String>> = listOf(
        "mitolog|mythology|norse|nordic myth|deuses gregos|nibelung" to "Mitologia",
        "autis|asperger|adhd|tdah|neurodiver|attention deficit|spectrum girl|diferenca invisivel" to "Neurodiversidade",
        "prepper|survival|sobreviv" to "Sobrevivência e preparação",
        "cookbook|culinaria|receitas|cooking|cozinha" to "Culinária",
        "graphic novel|comics|banda desenhada|manga|deadpool|the mask" to "Banda desenhada",
        "poem|poesia|poetry|poemas|teatro|drama" to "Poesia e teatro",
        "science fiction|ficcao cientifica|sci-fi|robo|space opera" to "Ficção científica",
        "fantasy|fantasia|dragoes|dragons" to "Fantasia",
        "horror|terror" to "Terror e suspense",
        "mystery|detective|thriller|crime|policial|assassin" to "Policial e thriller",
        "biography|autobiography|memoir|biografia|memorias|diario|diary|vida de" to "Biografia e memórias",
        "religion|christian|catholic|\\bgod\\b|\\bdeus\\b|santo|papa|jesus|cristo|spiritual|bible|biblia|evangelho|catequese|igreja|teolog|oracao|faith" to "Religião e espiritualidade",
        "parenting|parents|criancas|pais |filhos|family|familia|adolesc" to "Parentalidade e família",
        "self-help|happiness|habits|productivity|felicidade|autoajuda|success|declutter|arrum|morning|motivat" to "Desenvolvimento pessoal",
        "psychology|psicologia|psicanal|depress|mente|\\bmind\\b|brain|cerebro|trauma|anxiety|ansiedade|stress|emocoes" to "Psicologia e mente",
        "history|historia|\\bwar\\b|guerra|hitler|nazi|empire|imperio|revolution|revolucao" to "História",
        "science|ciencia|physics|evolution|cosmos|biology|plants|plantas|botan|minerais|natureza|nature|ecolog|chemistry|quimica" to "Ciência e natureza",
        "philosophy|filosofia|etica|ethics" to "Filosofia",
        "political|politica|society|sociedade|manifesto|technolog" to "Sociedade e política",
        "juvenile|young adult|infantil|kids|para criancas" to "Infantojuvenil",
        "dictionary|dicionario|manual|handbook|guia de campo|encyclopedia|enciclopedia|protocol" to REFERENCE,
        "humor|humour|comedy|comedia" to "Humor",
        "fiction|ficcao|romance|novel|contos|stories" to "Ficção literária"
    ).map { (re, c) -> Regex(re) to c }

    /** Hashtags por tema. Um livro fica com no máximo quatro. */
    private val tagRules: List<Pair<Regex, String>> = listOf(
        "autis|espectro|spectrum" to "autismo",
        "asperger" to "asperger",
        "adhd|tdah|attention deficit" to "adhd",
        "norse|nordic|odin|thor\\b" to "mitologianórdica",
        "greek myth|grega|grego" to "grécia",
        "robo|robot" to "robôs",
        "distop|dystop|handmaid|1984" to "distopia",
        "espaco|space|galax|star|planeta|alien" to "espaço",
        "hitler|nazi|holocaust|segunda guerra|world war" to "segundaguerra",
        "portugal|lusitan|d\\. teresa|ines de castro|filipa de lencastre|isabel de aragao|viriato|1822|lisboa" to "portugal",
        "neocatecumenal|kerigma|kiko|carmen hernandez" to "caminhoneocatecumenal",
        "catholic|catolic|papa|pope|santo|saint|igreja|church" to "catolicismo",
        "parent|pais |filhos|children|kids|crianc" to "parentalidade",
        "hygge|sisu|lagom|ikigai" to "estilodevida",
        "declutter|arrum|kondo|minimal" to "minimalismo",
        "\\bproductiv|\\btime\\b|\\bhours\\b|\\bmorning\\b|\\bmanha\\b|gestao do tempo" to "produtividade",
        "trauma|stress|anxiety|ansiedade" to "saúdemental",
        "survival|prepper|sobreviv" to "preparação",
        "unabomber|kaczynski" to "unabomber",
        "medic|doctor|medico|hospital|virus|pandemic" to "medicina",
        "dragon|dragao|wizard|feiticeiro|magia|magic" to "magia",
        "brio|bryo|musgo|moss" to "briófitas",
        "plant|planta|botan|halophyt" to "plantas",
        "fadas|fairy" to "fadas",
        "amor|love" to "amor",
        "viagem|travel|journey" to "viagens"
    ).map { (re, t) -> Regex(re) to t }

    data class Result(val category: String, val tags: List<String>)

    private fun seriesTag(title: String): String? {
        val m = Regex("""\(([^()#]+?),?\s*#\d""").find(title) ?: return null
        return tagify(m.groupValues[1])
    }

    fun tagify(s: String) = fold(s).replace(Regex("[^a-z0-9]"), "").take(30).ifBlank { null }

    fun classify(b: Book, extra: String = ""): Result {
        val authorF = fold(b.author)
        val text = fold(listOf(b.title, b.shelves.joinToString(" "), b.notes.take(200), extra).joinToString(" "))
        val surname = fold(Insights.firstAuthor(b.author)).split(Regex("[\\s.]+")).lastOrNull { it.isNotBlank() } ?: ""

        // Temas muito claros no título ou nas categorias mandam mais do que o autor
        val strong = setOf("Mitologia", "Neurodiversidade", "Sobrevivência e preparação", "Culinária", "Banda desenhada")
        val ruleHit = rules.firstOrNull { (re, _) -> re.containsMatchIn(text) }?.second
        val tokens = fold(b.author).split(Regex("[^a-z'-]+")).filter { it.length > 2 }
        val authorHit = byAuthor.entries.firstOrNull { (k, _) -> k.contains(' ') && (authorF.contains(k) || fold(b.title).contains(k)) }?.value
            ?: byAuthor[surname] ?: tokens.asReversed().firstNotNullOfOrNull { byAuthor[it] }
        val cat = folderCategory(b) ?: when {
            ruleHit != null && ruleHit in strong -> ruleHit
            authorHit != null -> authorHit
            ruleHit != null -> ruleHit
            else -> "Outros"
        }

        val tags = LinkedHashSet<String>()
        seriesTag(b.title)?.let { tags.add(it) }
        tagRules.forEach { (re, t) -> if (re.containsMatchIn(text) && tags.size < 4) tags.add(t) }
        if (tags.size < 4 && cat in setOf("Clássicos", "Ficção literária") && b.year in 1..1950) tags.add("clássico")
        if (tags.size < 4 && b.pages in 1..160) tags.add("leiturarápida")
        if (tags.size < 4 && b.pages > 600) tags.add("calhamaço")
        return Result(cat, tags.take(4))
    }

    /** Classifica sem internet todos os livros que ainda não têm categoria. */
    fun classifyMissing(): Int = synchronized(Library) { classifyLocked() }

    private fun classifyLocked(): Int {
        val books = Library.all.value
        var n = 0
        val out = books.map { b ->
            if (b.deleted || b.catManual || (b.category.isNotBlank() && b.category != "Outros")) b
            else {
                val r = classify(b)
                if (r.category == b.category) b
                else { n++; b.copy(category = r.category, tags = if (b.tagsManual) b.tags else (b.tags + r.tags).distinct()) }
            }
        }
        if (n > 0) Library.replaceAll(out)
        return n
    }
}
