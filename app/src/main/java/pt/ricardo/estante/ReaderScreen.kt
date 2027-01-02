@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package pt.ricardo.estante

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.input.pointer.positionChanged

import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.foundation.gestures.calculatePan

import androidx.compose.foundation.gestures.calculateZoom

import androidx.compose.foundation.gestures.awaitFirstDown

import androidx.compose.foundation.gestures.awaitEachGesture

import androidx.compose.foundation.gestures.detectTapGestures

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Cores de leitura: papel, sépia e noite. */
private data class ReadTheme(val id: String, val bg: Color, val fg: Color, val link: Color, val label: String)

private val themes = listOf(
    ReadTheme("papel", Color(0xFFFBF7EE), Color(0xFF24211C), Color(0xFF2F4A3A), "Papel"),
    ReadTheme("sepia", Color(0xFFF1E4C9), Color(0xFF3B2F1E), Color(0xFF7A4A1E), "Sépia"),
    ReadTheme("noite", Color(0xFF15140F), Color(0xFFD9D2C3), Color(0xFF9DBFA8), "Noite")
)

private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

/** Leitor de livros digitais. A cópia local já tem de estar descarregada. */
@Composable
fun ReaderScreen(bookId: String, file: EFile, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val b = Library.get(bookId)
    if (b == null) { LaunchedEffect(Unit) { onClose() }; return }

    // Abrir um livro conta como começar a lê-lo
    LaunchedEffect(bookId) {
        val s = b.state(r.me).status
        if (s != St.READING && s != St.READ) Library.updateState(bookId, r.me) { it.copy(status = St.READING, started = it.started.ifBlank { today() }) }
    }
    when {
        file.ext == "pdf" -> PdfReader(b, file, onClose)
        file.ext in Ebooks.comics -> ComicReader(b, file, onClose)
        else -> WebReader(b, file, onClose)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebReader(b: Book, file: EFile, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val toast = LocalToast.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    val chapters by produceState<Result<List<Chapter>>?>(null, file.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { Ebooks.prepare(Shelf.file(ctx, file), file.ext, Shelf.prepared(ctx, file)) }.also {
                // A sinopse que vem dentro do ficheiro, se o livro ainda não tiver nenhuma
                val d = Ebooks.description(Shelf.prepared(ctx, file))
                if (d.isNotBlank()) synchronized(Library) {
                    Library.get(b.id)?.let { cur -> if (cur.synopsis.isBlank()) Library.upsert(cur.copy(synopsis = d)) }
                }
            }
        }
    }
    // Vindo de uma citação, abre-se nesse sítio; senão, onde se ficou
    val jump = remember {
        ReaderJump.pending?.takeIf { it.first == b.id && it.second.file == file.id }?.second.also { ReaderJump.pending = null }
    }
    var goQuote by remember { mutableStateOf(jump) }
    val saved = jump?.let { "${it.ch}:${it.at}" } ?: b.state(r.me).epos
    var chapter by remember { mutableIntStateOf(saved.substringBefore(':').toIntOrNull() ?: 0) }
    var startFrac by remember { mutableFloatStateOf(saved.substringAfter(':', "0").toFloatOrNull() ?: 0f) }
    var selected by remember { mutableStateOf<Pair<String, Float>?>(null) }   // texto escolhido e posição
    // Aberto numa citação: não se mexe no sítio onde se ia a ler até se virar uma página
    var userMoved by remember { mutableStateOf(jump == null) }
    var frac by remember { mutableFloatStateOf(startFrac) }
    var bars by remember { mutableStateOf(true) }
    var toc by remember { mutableStateOf(false) }
    var atEnd by remember { mutableStateOf(false) }
    var font by remember { mutableIntStateOf(prefs.fontScale) }
    var theme by remember { mutableStateOf(themes.firstOrNull { it.id == prefs.readerTheme } ?: themes[0]) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var paged by remember { mutableStateOf(prefs.pagedReader) }
    var viewW by remember { mutableIntStateOf(0) }   // tamanho da vista em px CSS
    var viewH by remember { mutableIntStateOf(0) }

    val list = chapters?.getOrNull()
    val total = list?.sumOf { it.size.coerceAtLeast(1) }?.toFloat() ?: 1f
    val pct = if (list.isNullOrEmpty()) 0 else (((list.take(chapter).sumOf { it.size.coerceAtLeast(1) } + list[chapter.coerceIn(0, list.size - 1)].size * frac) / total) * 100).toInt().coerceIn(0, 100)

    // Guardar a posição sem escrever a cada pixel
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(chapter, frac, pct) }.debounce(1200).collect { (c, f, p) ->
            if (!userMoved) return@collect
            Library.updateState(b.id, r.me) { s ->
                s.copy(epos = "$c:${"%.4f".format(java.util.Locale.ROOT, f)}", pct = p, page = if (b.pages > 0) b.pages * p / 100 else s.page)
            }
        }
    }

    fun css(): String {
        val t = theme
        val base = "html,body{background:${hex(t.bg)} !important;color:${hex(t.fg)} !important}" +
            "body{margin:0 auto !important;padding:28px 22px 120px !important;max-width:38em;font-family:Georgia,'Noto Serif',serif !important;" +
            "line-height:1.6 !important;-webkit-text-size-adjust:none}" +
            "body *{background-color:transparent !important;color:inherit !important;max-width:100%}" +
            "p{line-height:1.6 !important;margin:0 0 .8em !important}" +
            "img,svg{max-width:100% !important;height:auto !important}" +
            "a{color:${hex(t.link)} !important}" +
            "body .est-q{text-decoration:underline !important;text-decoration-color:${hex(t.link)} !important;text-decoration-thickness:2px !important;text-underline-offset:3px}" +
            "body .est-now{background-color:${hex(t.link)}1F !important;box-shadow:0 0 0 6px ${hex(t.link)}1F;border-radius:4px;transition:background-color .3s}"
        // Páginas: o texto é partido em colunas do tamanho do ecrã, com margem, e anda-se de lado.
        // Usa-se o tamanho real da vista (em px CSS), porque o vh/vw da WebView nem sempre é fiável.
        val hCss = if (viewH > 100) "${viewH}px" else "100vh"
        val wCss = if (viewW > 100) "${viewW}px" else "100vw"
        val colCss = if (viewW > 100) "${viewW - 48}px" else "calc(100vw - 48px)"
        val imgCss = if (viewH > 100) "${viewH - 90}px" else "calc(100vh - 90px)"
        val pages = if (!paged) "" else
            "html{height:100% !important;overflow:hidden !important;overscroll-behavior:none;touch-action:pinch-zoom}" +
            "body{height:$hCss !important;width:$wCss !important;min-height:0 !important;max-width:none !important;margin:0 !important;padding:30px 24px 44px !important;" +
            "box-sizing:border-box !important;column-width:$colCss !important;column-gap:48px !important;column-fill:auto !important;overflow:visible !important;float:none !important;position:static !important}" +
            "img,svg{max-height:$imgCss !important;object-fit:contain;break-inside:avoid}" +
            "p{orphans:2;widows:2}"
        return (base + pages).replace("'", "\\'")
    }

    fun styleJs(restore: Float?) = """
        (function(){
          var P=${if (paged) "true" else "false"};
          window.__estW=${if (viewW > 100) viewW else 0};
          window.__estWd=function(){return window.__estW||document.documentElement.clientWidth||innerWidth;};
          var keep=(window.__estPaged&&P&&window.__estF!=null)?window.__estF:null;
          window.__estPaged=P;
          var s=document.getElementById('estante-css');
          if(!s){s=document.createElement('style');s.id='estante-css';(document.head||document.documentElement).appendChild(s);}
          s.textContent='${css()}';
          if(window.__estFix)__estFix();
          if(!window.__estFind){
            // Páginas por deslocação do texto (transform), e não por scroll: mexer no texto
            // (realces, sublinhados) fazia a WebView voltar ao início e a página saltava.
            window.__estX=function(){ return window.__estPaged?(window.__estP||0)*__estWd():0; };
            // Conta as páginas com o texto no sítio original (o deslocamento muda a medida de forma
            // diferente consoante a versão da WebView), e guarda a conta até o texto mudar.
            window.__estPages=function(){
              if(!window.__estPaged)return 1;
              if(window.__estN)return window.__estN;
              var b=document.body, t=b.style.transform;
              b.style.transform='none';
              var sw=b.scrollWidth;
              b.style.transform=t;
              window.__estN=Math.max(1,Math.round((sw+24)/__estWd()));
              return window.__estN;
            };
            window.__estMax=function(){ return (__estPages()-1)*__estWd(); };
            window.__estFix=function(){
              window.__estN=0;
              var m=document.getElementById('est-end'); if(m)m.remove();
              if(!window.__estPaged){ document.body.style.transform=''; window.__estP=0; }
              if(scrollX!==0)window.scrollTo(0,scrollY);
            };
            window.__estCur=function(){ return Math.min(window.__estP||0, __estPages()-1); };
            window.__estReport=function(){
              if(window.__estPaged){var n=__estPages(),p=__estCur();window.__estF=n>1?p/(n-1):1;Est.pos(window.__estF,p>=n-1);}
              else{var m=document.documentElement.scrollHeight-innerHeight;Est.pos(m>0?scrollY/m:1,scrollY>=m-4);}
            };
            window.__estGo=function(p,smooth){
              var n=__estPages(); p=Math.max(0,Math.min(n-1,p));
              window.__estP=p;
              document.body.style.transform='translate3d('+(-p*__estWd())+'px,0,0)';
              if(scrollX!==0)window.scrollTo(0,0);
              window.__estF=n>1?p/(n-1):1; Est.pos(window.__estF,p>=n-1);
            };
            window.__estPage=function(d){
              window.__estMoved=true;
              var n=__estPages(),p=__estCur();
              if(d>0){ if(p>=n-1)Est.next(); else __estGo(p+1,true); }
              else { if(p<=0)Est.prev(); else __estGo(p-1,true); }
            };
            window.__estBlocks=function(){
              var all=document.body.querySelectorAll('p,div,h1,h2,h3,h4,h5,h6,li,blockquote,dd,dt,td,pre');
              var out=[];
              for(var i=0;i<all.length;i++){var e=all[i];
                if(e.querySelector('p,div,h1,h2,h3,h4,h5,h6,li,blockquote,dd,dt,td,pre'))continue;
                var t=(e.textContent||'').replace(/­/g,'').replace(/\s+/g,' ').trim();
                if(t)out.push([e,t]);}
              return out;};
            window.__estLast=0;
            window.__estFind=function(k){
              var b=window.__estBlocks(); if(!b.length)return false;
              var n=b.length, s=Math.min(window.__estLast,n-1);
              for(var d=0;d<n;d++){var i=(s+d)%n; if(b[i][1].indexOf(k)>=0){
                window.__estLast=i; var e=b[i][0];
                var old=document.querySelector('.est-now'); if(old)old.classList.remove('est-now');
                e.classList.add('est-now');
                if(window.__estPaged){
                  var rr=e.getClientRects()[0]||e.getBoundingClientRect();
                  var pg=Math.floor((rr.left+__estX()+4)/__estWd());
                  if(pg!==__estCur())__estGo(pg,true);
                } else {
                  var r=e.getBoundingClientRect();
                  if(r.top<innerHeight*0.12||r.bottom>innerHeight*0.85)
                    window.scrollTo({top:scrollY+r.top-innerHeight*0.25,behavior:'smooth'});
                }
                return true;}}
              return false;};
            window.__estFirst=function(){
              var b=window.__estBlocks();
              for(var i=0;i<b.length;i++){var r=b[i][0].getBoundingClientRect();
                if(r.bottom>8&&r.right>0&&r.left<__estWd())return b[i][1].substring(0,80);}
              return '';};
            window.__estWithin=function(f){
              var e=document.querySelector('.est-now'); if(!e||!window.__estPaged)return;
              var rs=e.getClientRects(), tot=0, acc=0, i;
              for(i=0;i<rs.length;i++)tot+=rs[i].height*rs[i].width;
              if(!tot)return;
              for(i=0;i<rs.length;i++){acc+=rs[i].height*rs[i].width; if(acc/tot>=f)break;}
              var r=rs[Math.min(i,rs.length-1)], pg=Math.floor((r.left+__estX()+4)/__estWd());
              if(pg>__estCur())__estGo(pg,true);
            };
            window.__estSelAt=function(){
              var sel=getSelection(); if(!sel.rangeCount)return 0;
              var r=sel.getRangeAt(0).getClientRects()[0]||sel.getRangeAt(0).getBoundingClientRect();
              if(window.__estPaged){var n=__estPages(),pg=Math.floor((r.left+__estX()+4)/__estWd());return n>1?pg/(n-1):0;}
              var m=document.documentElement.scrollHeight-innerHeight; return m>0?Math.max(0,Math.min(1,(r.top+scrollY)/m)):0;
            };
            window.__estQuote=function(k0){
              var b=window.__estBlocks(), i=b.length, L=[50,25,12];
              for(var j=0;j<L.length&&i>=b.length;j++){ var k=k0.substring(0,L[j]);
                for(i=0;i<b.length;i++){ if(b[i][1].indexOf(k)>=0)break; } }
              if(i>=b.length)return false;
              var e=b[i][0];
              if(window.__estPaged){var rr=e.getClientRects()[0]||e.getBoundingClientRect(); __estGo(Math.floor((rr.left+__estX()+4)/__estWd()),false);}
              else{var r=e.getBoundingClientRect(); window.scrollTo(0,scrollY+r.top-innerHeight*0.25);}
              e.classList.add('est-now'); setTimeout(function(){e.classList.remove('est-now');},4000);
              return true;
            };
            // Sublinhar as citações guardadas: procura o texto ignorando espaços e mudanças de parágrafo
            window.__estMarked=window.__estMarked||{};
            window.__estMark=function(list){
              var keepX=scrollX, keepY=scrollY, keepP=window.__estPaged?__estCur():0;   // mexer no texto faz a página voltar ao início: guarda-se o sítio
              list.forEach(function(q){
                var k=q.replace(/[\s­]+/g,''); if(k.length<3||window.__estMarked[k])return;
                var nodes=[], w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null), n;
                while((n=w.nextNode())){ if(n.parentNode&&n.parentNode.closest&&n.parentNode.closest('script,style'))continue; nodes.push(n); }
                var flat='', map=[];
                for(var i=0;i<nodes.length;i++){var t=nodes[i].data;
                  for(var j=0;j<t.length;j++){var ch=t[j]; if(/\s/.test(ch)||ch==='­')continue; flat+=ch; map.push([i,j]);}}
                var at=flat.indexOf(k); if(at<0)return;
                window.__estMarked[k]=1;
                var a=map[at], z=map[at+k.length-1];
                // embrulha cada pedaço de texto entre o início e o fim, do fim para o princípio
                for(var i=z[0];i>=a[0];i--){
                  var node=nodes[i], s0=(i===a[0])?a[1]:0, e0=(i===z[0])?z[1]+1:node.data.length;
                  if(e0<=s0||!node.data.substring(s0,e0).trim())continue;
                  var r=document.createRange(); r.setStart(node,s0); r.setEnd(node,e0);
                  var m=document.createElement('span'); m.className='est-q';
                  try{ r.surroundContents(m); }catch(err){}
                }
              });
              window.__estN=0;
              var back=function(){ if(window.__estPaged){__estFix();__estGo(keepP,false);} else window.scrollTo(keepX,keepY); };
              back(); setTimeout(back,0); requestAnimationFrame(back);
            };
            window.__estRelayout=function(){
              if(!window.__estPaged){__estFix();return;}
              var n0=__estPages(), p0=__estCur(); __estFix(); var n=__estPages();
              // Se o número de páginas não mudou, fica-se na mesma página (nunca andar para trás sozinho)
              if(n===n0)__estGo(p0,false);
              else if(window.__estF!=null)__estGo(Math.round(window.__estF*(n-1)),false);
            };
          }
          if(!window.__est){
            window.__est=1;
            var t=null, swiped=0, sx=0, sy=0, hadSel=false, st=null;
            document.addEventListener('selectionchange',function(){ if(st)clearTimeout(st); st=setTimeout(function(){
              var x=getSelection().toString().replace(/\s+/g,' ').trim();
              Est.sel(x.substring(0,3000), x?__estSelAt():0); },300);});
            window.addEventListener('scroll',function(){ if(t)return; t=setTimeout(function(){t=null;
              // Nas páginas, se alguma coisa deixou o texto a meio de duas páginas, encaixa na mais próxima
              if(window.__estPaged){ if(scrollX!==0)window.scrollTo(0,0); return; }
              __estReport();},200);});
            // O deslizar para os lados é tratado pela app (fora da página), para não lutar com a WebView
            document.addEventListener('touchstart',function(){hadSel=!!getSelection().toString();},{passive:true});
            document.addEventListener('click',function(e){ if(hadSel)return;
              if(e.target.closest&&e.target.closest('a'))return;
              // Nas páginas, as bordas já foram tratadas pela app: aqui só chega o toque no meio
              if(window.__estPaged){Est.tap(0);return;}
              var x=e.clientX/innerWidth; Est.tap(x<0.28?-1:(x>0.72?1:0)); });
            window.addEventListener('resize',function(){setTimeout(__estRelayout,120);});
            window.addEventListener('load',function(){ __estRelayout(); });
          }
          __estFix();
          ${if (restore != null) """
            if(P){ __estGo(Math.round($restore*(__estPages()-1)),false); window.__estMoved=false; setTimeout(function(){ if(!window.__estMoved){ __estFix(); __estGo(Math.round($restore*(__estPages()-1)),false);} },250); }
            else { var m=document.documentElement.scrollHeight-innerHeight; window.scrollTo(0, m*$restore); }
          """ else ""}
          if(${if (restore == null) "true" else "false"}){
            if(P&&keep!=null){ window.__estF=keep; setTimeout(__estRelayout,60); }
            else if(P){ window.__estF=0; __estGo(0,false); }
          }
          __estReport();
          Est.ready();
        })();
    """.trimIndent()

    // Leitura em voz alta
    val narr by Narrator.state.collectAsState()
    val speaking = narr?.let { it.bookId == b.id && it.fileId == file.id } == true
    /** Começa a ler no primeiro parágrafo que está no ecrã (e não numa estimativa pela posição). */
    fun startHere() {
        val l = list ?: return
        val w = web
        if (w == null) { Narrator.start(ctx, b, file, l, chapter, frac, r.me); return }
        w.evaluateJavascript("window.__estFirst?window.__estFirst():''") { res ->
            val t = runCatching { org.json.JSONArray("[$res]").getString(0) }.getOrNull()
            Narrator.start(ctx, b, file, l, chapter, frac, r.me, t)
        }
    }
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { startHere() }
    fun listen() {
        if (list == null) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else startHere()
    }
    LaunchedEffect(Unit) { Narrator.message.collect { m -> if (m != null) { toast(m); Narrator.message.value = null } } }

    fun turn(dir: Int) = web?.evaluateJavascript(
        """(function(){ if(window.__estPaged){__estPage($dir);return;} var h=innerHeight-64;var m=document.documentElement.scrollHeight-innerHeight;
           if($dir>0){ if(scrollY>=m-4){Est.next();} else {scrollBy(0,h);} }
           else { if(scrollY<=4){Est.prev();} else {scrollBy(0,-h);} } })();""", null
    )

    var shown by remember { mutableStateOf(false) }

    fun load(i: Int, at: Float) {
        val l = list ?: return
        if (i !in l.indices) return
        chapter = i; startFrac = at; shown = false; atEnd = false
        web?.loadUrl(File(Shelf.prepared(ctx, file), l[i].path).toURI().toString())
    }

    // Num parágrafo que passa para a página seguinte, vira-se a página quando a voz lá chega
    val within by Narrator.within.collectAsState()
    LaunchedEffect(within, speaking, paged) {
        if (speaking && paged && within > 0f) web?.evaluateJavascript(
            "window.__estWithin&&__estWithin(${"%.3f".format(java.util.Locale.ROOT, within)})", null
        )
    }

    // O texto acompanha a voz: muda de capítulo e desliza até ao parágrafo que está a ser lido
    LaunchedEffect(narr?.chapter, narr?.para, speaking, shown) {
        val n = narr
        if (n == null || !speaking) {
            web?.evaluateJavascript("(function(){var o=document.querySelector('.est-now'); if(o)o.classList.remove('est-now');})()", null)
            return@LaunchedEffect
        }
        if (n.chapter != chapter) load(n.chapter, n.frac)
        else if (shown) {
            // Procura o parágrafo pelo texto; só se não o encontrar usa a posição aproximada
            val k = Narrator.currentText()?.replace("\u00AD", "")?.replace(Regex("\\s+"), " ")?.trim()?.take(60).orEmpty()
            val q = org.json.JSONObject.quote(k)
            web?.evaluateJavascript(
                "(function(){ if(window.__estFind && $q.length>2 && window.__estFind($q)) return;" +
                    "var f=${"%.4f".format(java.util.Locale.ROOT, n.frac)};" +
                    "if(window.__estPaged){__estGo(Math.round(f*(__estPages()-1)),true);return;}" +
                    "window.scrollTo({top:(document.documentElement.scrollHeight-innerHeight)*f,behavior:'smooth'}); })()", null
            )
        }
    }

    Box(Modifier.fillMaxSize().background(theme.bg)) {
        when {
            chapters == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = theme.link)
                Text("A preparar o livro…", color = theme.fg, modifier = Modifier.padding(top = 12.dp))
            }
            list == null -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Não consegui abrir este livro", style = MaterialTheme.typography.titleMedium, color = theme.fg)
                Text(chapters?.exceptionOrNull()?.message ?: "", color = theme.fg, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = onClose) { Text("Voltar") }
            }
            else -> AndroidView(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .then(Modifier),
                factory = { c ->
                    WebView(c).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = android.view.View.OVER_SCROLL_NEVER
                        // Páginas: o gesto de lado é apanhado aqui. A WebView recebe só toques e toques longos
                        // (para seleccionar texto), e nunca arrasta o texto para o meio de duas páginas.
                        val density = c.resources.displayMetrics.density
                        val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
                        var downX = 0f; var downY = 0f; var swiping = false; var downAt = 0L
                        setOnTouchListener { v, e ->
                            if (!paged) return@setOnTouchListener false
                            when (e.actionMasked) {
                                android.view.MotionEvent.ACTION_DOWN -> {
                                    downX = e.x; downY = e.y; swiping = false; downAt = e.eventTime; false
                                }
                                android.view.MotionEvent.ACTION_MOVE -> {
                                    val dx = e.x - downX; val dy = e.y - downY
                                    if (!swiping && kotlin.math.abs(dx) > slop * 1.5f && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f &&
                                        e.eventTime - downAt < 450   // depois disto é um toque longo, para seleccionar
                                    ) {
                                        swiping = true
                                        val cancel = android.view.MotionEvent.obtain(e).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                                        (v as WebView).onTouchEvent(cancel); cancel.recycle()
                                    }
                                    swiping
                                }
                                android.view.MotionEvent.ACTION_UP -> {
                                    val dx = e.x - downX; val dy = e.y - downY
                                    if (swiping) {
                                        swiping = false
                                        if (kotlin.math.abs(dx) > 40 * density) {
                                            userMoved = true; bars = false
                                            (v as WebView).evaluateJavascript("__estPage(${if (dx < 0) 1 else -1})", null)
                                        }
                                        true
                                    } else {
                                        // Toque rápido nas bordas: vira a página aqui mesmo (não se confia nas contas da página)
                                        val tap = e.eventTime - downAt < 350 && kotlin.math.abs(dx) < slop && kotlin.math.abs(dy) < slop
                                        val zone = e.x / v.width.coerceAtLeast(1)
                                        if (tap && (zone < 0.28f || zone > 0.72f)) {
                                            val cancel = android.view.MotionEvent.obtain(e).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                                            (v as WebView).onTouchEvent(cancel); cancel.recycle()
                                            userMoved = true; bars = false
                                            v.evaluateJavascript(
                                                "(function(){ if(getSelection().toString()){getSelection().removeAllRanges();return;} __estPage(${if (zone > 0.72f) 1 else -1}); })()", null
                                            )
                                            true
                                        } else false
                                    }
                                }
                                android.view.MotionEvent.ACTION_CANCEL -> { val was = swiping; swiping = false; was }
                                else -> swiping
                            }
                        }
                        addOnLayoutChangeListener { v, l, t, rr, bb, _, _, _, _ ->
                            val d = v.resources.displayMetrics.density
                            val nw = ((rr - l) / d).toInt(); val nh = ((bb - t) / d).toInt()
                            if (nw > 100 && nh > 100 && (nw != viewW || nh != viewH)) {
                                val first = viewW == 0
                                viewW = nw; viewH = nh
                                // Tamanho novo (ou o primeiro a sério): refaz as páginas no mesmo ponto
                                if (!first || shown) (v as WebView).evaluateJavascript(styleJs(null), null)
                            }
                        }
                        setBackgroundColor(theme.bg.toArgb())
                        alpha = 0f
                        settings.javaScriptEnabled = true
                        @Suppress("DEPRECATION")
                        settings.allowFileAccess = true
                        settings.textZoom = font
                        settings.builtInZoomControls = false
                        addJavascriptInterface(object {
                            @JavascriptInterface fun pos(f: Float, end: Boolean) { post { frac = f.coerceIn(0f, 1f); atEnd = end && chapter == list.size - 1 } }
                            @JavascriptInterface fun tap(d: Int) { post { if (d == 0) bars = !bars else { userMoved = true; bars = false; turn(d) } } }
                            @JavascriptInterface fun next() { post { if (chapter < list.size - 1) load(chapter + 1, 0f) else atEnd = true } }
                            @JavascriptInterface fun prev() { post { if (chapter > 0) load(chapter - 1, 1f) } }
                            @JavascriptInterface fun swipe() { post { userMoved = true; bars = false } }
                            @JavascriptInterface fun sel(t: String, at: Float) { post { selected = if (t.length >= 3) t to at else null } }
                            @JavascriptInterface fun ready() { post {
                                val qs = Library.get(b.id)?.quotes.orEmpty().filter { it.file == file.id && it.ch == chapter }.map { it.text }
                                if (qs.isNotEmpty()) evaluateJavascript("window.__estMark&&__estMark(${org.json.JSONArray(qs)})", null)
                                goQuote?.let { q ->
                                    goQuote = null
                                    val k = org.json.JSONObject.quote(q.text.replace(Regex("\\s+"), " ").trim().take(50))
                                    evaluateJavascript("window.__estQuote&&__estQuote($k)", null)
                                }
                                if (!shown) { shown = true; animate().alpha(1f).setDuration(160).start() } } }
                        }, "Est")
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) {
                                view.evaluateJavascript(styleJs(startFrac), null)
                            }
                            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                                val u = req.url
                                if (u.scheme != "file") return true   // links externos não se abrem dentro do livro
                                val path = u.path ?: return true
                                val base = Shelf.prepared(ctx, file).canonicalPath + "/"
                                val rel = File(path).canonicalPath.removePrefix(base)
                                val i = list.indexOfFirst { it.path == rel }
                                if (i >= 0 && i != chapter) { load(i, 0f); return true }
                                return false
                            }
                        }
                        web = this
                        loadUrl(File(Shelf.prepared(ctx, file), list[chapter.coerceIn(0, list.size - 1)].path).toURI().toString())
                        alpha = 0f
                    }
                },
                update = { v ->
                    if (v.settings.textZoom != font) {
                        v.settings.textZoom = font
                        v.postDelayed({ v.evaluateJavascript("window.__estRelayout&&__estRelayout()", null) }, 250)
                    }
                }
            )
        }

        // Texto escolhido: guardar como citação
        AnimatedVisibility(
            selected != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp)
        ) {
            Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(24.dp), shadowElevation = 6.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                    TextButton(onClick = {
                        val (t, at) = selected ?: return@TextButton
                        val l = list.orEmpty()
                        val tot = l.sumOf { it.size.coerceAtLeast(1) }.toFloat().coerceAtLeast(1f)
                        val p = if (l.isEmpty()) -1 else (((l.take(chapter).sumOf { it.size.coerceAtLeast(1) } + (l.getOrNull(chapter)?.size ?: 0) * at) / tot) * 100).toInt().coerceIn(0, 100)
                        val q = Quote(System.currentTimeMillis(), t, page = if (b.pages > 0 && p >= 0) (b.pages * p / 100).coerceAtLeast(1) else 0,
                            file = file.id, ch = chapter, at = at, pct = p)
                        synchronized(Library) { Library.get(b.id)?.let { cur -> Library.upsert(cur.copy(quotes = cur.quotes + q)) } }
                        web?.evaluateJavascript("getSelection().removeAllRanges(); window.__estMark&&__estMark(${org.json.JSONArray(listOf(t))})", null)
                        selected = null
                        toast("Citação guardada na ficha do livro")
                    }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary)) {
                        Icon(Icons.Outlined.FormatQuote, null); Spacer(Modifier.width(6.dp)); Text("Guardar citação")
                    }
                }
            }
        }

        // Barras: aparecem e desaparecem com um toque no meio do ecrã
        AnimatedVisibility(bars, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(color = theme.bg.copy(alpha = 0.96f), contentColor = theme.fg) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Fechar o livro") }
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        list?.getOrNull(chapter)?.let { Text(it.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    IconButton(onClick = { toc = true }) { Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, "Capítulos") }
                }
            }
        }
        AnimatedVisibility(bars || atEnd || speaking, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.BottomCenter)) {
            Surface(color = theme.bg.copy(alpha = 0.96f), contentColor = theme.fg) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    if (atEnd) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        Text("Chegaste ao fim.", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            Library.updateState(b.id, r.me) { Progress.finish(it, b.pages, today()) }
                            if (prefs.removeWhenRead) scope.launch {
                                delay(300)
                                withContext(Dispatchers.IO) { Library.get(b.id)?.let { Shelf.remove(ctx, it) } }
                            }
                            toast(if (prefs.removeWhenRead) "Marcado como lido. A cópia saiu do telemóvel." else "Marcado como lido")
                            onClose()
                            Finish.ask.value = Finish.Ask(b.id)
                        }) { Text("Marcar como lido") }
                    }
                    if (speaking) narr?.let { n ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                            IconButton(onClick = { Narrator.skip(-1) }) { Icon(Icons.Outlined.FastRewind, "Parágrafo anterior") }
                            androidx.compose.material3.FilledIconButton(onClick = { Narrator.toggle() }) {
                                Icon(if (n.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (n.playing) "Pausa" else "Continuar")
                            }
                            IconButton(onClick = { Narrator.skip(1) }) { Icon(Icons.Outlined.FastForward, "Parágrafo seguinte") }
                            TextButton(onClick = {
                                val rs = Narrator.rates
                                Narrator.setRate(ctx, rs[(rs.indexOf(n.rate).coerceAtLeast(0) + 1) % rs.size])
                            }) { Text("${"%.1f".format(n.rate).replace('.', ',')}×") }
                            val lg by Narrator.lang.collectAsState()
                            TextButton(onClick = { Narrator.nextLanguage(ctx) }) {
                                Text((lg?.language ?: "pt").uppercase())
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { Narrator.stop() }) { Text("Parar") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$pct%", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(48.dp))
                        Text(if (list != null) "Capítulo ${chapter + 1} de ${list.size}" else "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        if (!speaking) IconButton(onClick = { listen() }) { Icon(Icons.Outlined.Headphones, "Ouvir em voz alta") }
                        IconButton(onClick = { font = (font - 10).coerceAtLeast(70); prefs.fontScale = font }) { Icon(Icons.Outlined.TextDecrease, "Letra mais pequena") }
                        IconButton(onClick = { font = (font + 10).coerceAtMost(220); prefs.fontScale = font }) { Icon(Icons.Outlined.TextIncrease, "Letra maior") }
                        IconButton(onClick = {
                            paged = !paged; prefs.pagedReader = paged
                            load(chapter, frac)
                        }) {
                            Icon(if (paged) Icons.Outlined.SwapVert else Icons.Outlined.AutoStories,
                                if (paged) "Passar a deslizar o texto" else "Passar a virar páginas")
                        }
                        IconButton(onClick = {
                            theme = themes[(themes.indexOf(theme) + 1) % themes.size]; prefs.readerTheme = theme.id
                            web?.setBackgroundColor(theme.bg.toArgb())
                            web?.evaluateJavascript(styleJs(null), null)
                        }) { Icon(Icons.Outlined.Contrast, "Cores: ${theme.label}") }
                    }
                }
            }
        }
    }

    if (toc && list != null) {
        ModalBottomSheet(onDismissRequest = { toc = false }) {
            val st = rememberLazyListState(initialFirstVisibleItemIndex = (chapter - 3).coerceAtLeast(0))
            LazyColumn(state = st, modifier = Modifier.padding(bottom = 24.dp)) {
                itemsIndexed(list) { i, c ->
                    ListItem(
                        headlineContent = { Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        colors = ListItemDefaults.colors(
                            containerColor = if (i == chapter) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        modifier = Modifier.clickable { toc = false; if (speaking) Narrator.jump(i) else load(i, 0f) }
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (userMoved) Library.updateState(b.id, r.me) { s -> s.copy(epos = "$chapter:${"%.4f".format(java.util.Locale.ROOT, frac)}", pct = pct) }
            web?.destroy()
        }
    }
}

// ---------- PDF ----------

private class PdfDoc(f: File) {
    private val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val lock = Mutex()
    val count = renderer.pageCount
    val ratios = FloatArray(count) { 1.414f }

    init {
        // Proporções das primeiras páginas, para a lista não saltar ao desenhar
        for (i in 0 until minOf(count, 400)) renderer.openPage(i).use { ratios[i] = it.height.toFloat() / it.width }
        if (count > 400) for (i in 400 until count) ratios[i] = ratios[0]
    }

    suspend fun render(i: Int, width: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            renderer.openPage(i).use { p ->
                val h = (width * p.height.toFloat() / p.width).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    fun close() { runCatching { renderer.close(); fd.close() } }
}

@Composable
private fun PdfReader(b: Book, file: EFile, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val prefs = remember { Prefs(ctx) }
    val doc by produceState<Result<PdfDoc>?>(null, file.id) {
        value = withContext(Dispatchers.IO) { runCatching { PdfDoc(Shelf.file(ctx, file)) } }
    }
    var night by remember { mutableStateOf(prefs.readerTheme == "noite") }
    var bars by remember { mutableStateOf(true) }
    val startPage = b.state(r.me).epos.removePrefix("p:").toIntOrNull() ?: 0
    val list = rememberLazyListState(initialFirstVisibleItemIndex = startPage)
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }

    DisposableEffect(doc) { onDispose { doc?.getOrNull()?.close() } }

    val d = doc?.getOrNull()
    LaunchedEffect(d) {
        if (d == null) return@LaunchedEffect
        snapshotFlow { list.firstVisibleItemIndex }.debounce(1000).collect { p ->
            val pct = ((p + 1) * 100 / d.count.coerceAtLeast(1)).coerceIn(0, 100)
            Library.updateState(b.id, r.me) { s -> s.copy(epos = "p:$p", pct = pct, page = if (b.pages > 0) b.pages * pct / 100 else p + 1) }
        }
    }

    val invert = remember { ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))) }

    Box(Modifier.fillMaxSize().background(if (night) Color(0xFF15140F) else Color(0xFFE9E4DA))) {
        when {
            doc == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            d == null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Não consegui abrir este PDF", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onClose) { Text("Voltar") }
            }
            else -> LazyColumn(
                state = list, verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize().statusBarsPadding().clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { bars = !bars }
            ) {
                items(d.count) { i ->
                    val bmp by produceState<Bitmap?>(null, i) { value = runCatching { d.render(i, widthPx) }.getOrNull() }
                    Box(Modifier.fillMaxWidth().aspectRatio(1f / d.ratios[i]).background(Color.White)) {
                        bmp?.let { Image(it.asImageBitmap(), "Página ${i + 1}", contentScale = ContentScale.FillWidth, colorFilter = if (night) invert else null, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
        }
        AnimatedVisibility(bars, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Fechar o livro") }
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (d != null) Text("Página ${list.firstVisibleItemIndex + 1} de ${d.count}", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { night = !night; prefs.readerTheme = if (night) "noite" else "papel" }) { Icon(Icons.Outlined.Contrast, "Modo noite") }
                }
            }
        }
    }
}

private inline fun <T> PdfRenderer.Page.use(block: (PdfRenderer.Page) -> T): T = try { block(this) } finally { close() }


/**
 * Banda desenhada: uma página de cada vez, a deslizar para o lado.
 * Dois toques ou dois dedos para ampliar; com a página ampliada, arrasta-se para ver os cantos.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ComicReader(b: Book, file: EFile, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val pages by produceState<Result<List<File>>?>(null, file.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dir = Shelf.prepared(ctx, file)
                Ebooks.prepare(Shelf.file(ctx, file), file.ext, dir).map { File(dir, it.path) }
            }
        }
    }
    val list = pages?.getOrNull()
    var bars by remember { mutableStateOf(true) }
    val start = b.state(r.me).epos.removePrefix("p:").toIntOrNull() ?: 0
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = start) { list?.size ?: 0 }
    val scope = rememberCoroutineScope()

    LaunchedEffect(list) {
        if (list == null) return@LaunchedEffect
        snapshotFlow { pager.currentPage }.debounce(800).collect { p ->
            val pct = ((p + 1) * 100 / list.size.coerceAtLeast(1)).coerceIn(0, 100)
            Library.updateState(b.id, r.me) { s -> s.copy(epos = "p:$p", pct = pct, page = p + 1) }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF111111))) {
        when {
            pages == null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text("A preparar as páginas…", color = Color.White, modifier = Modifier.padding(top = 12.dp))
            }
            list == null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Não consegui abrir esta banda desenhada", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(pages?.exceptionOrNull()?.message ?: "", style = MaterialTheme.typography.bodyMedium, color = Color.LightGray,
                    modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = onClose) { Text("Voltar") }
            }
            else -> androidx.compose.foundation.pager.HorizontalPager(
                state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()
            ) { i ->
                var scale by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                val zoomed = scale > 1.02f
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(i) {
                            detectTapGestures(
                                onDoubleTap = { if (zoomed) { scale = 1f; offset = androidx.compose.ui.geometry.Offset.Zero } else scale = 2.5f },
                                onTap = { pos ->
                                    val x = pos.x / size.width
                                    when {
                                        zoomed -> bars = !bars
                                        x < 0.25f -> scope.launch { pager.animateScrollToPage((i - 1).coerceAtLeast(0)) }
                                        x > 0.75f -> scope.launch { pager.animateScrollToPage((i + 1).coerceAtMost(list.size - 1)) }
                                        else -> bars = !bars
                                    }
                                }
                            )
                        }
                        .pointerInput(i) {
                            // Dois dedos amplia sempre; um dedo só arrasta a imagem quando já está ampliada
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val ev = awaitPointerEvent()
                                    val zoom = ev.calculateZoom(); val pan = ev.calculatePan()
                                    if (ev.changes.size > 1 || scale > 1.02f) {
                                        val ns = (scale * zoom).coerceIn(1f, 5f)
                                        scale = ns
                                        offset = if (ns <= 1.02f) androidx.compose.ui.geometry.Offset.Zero else {
                                            val maxX = size.width * (ns - 1) / 2; val maxY = size.height * (ns - 1) / 2
                                            androidx.compose.ui.geometry.Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                                        }
                                        ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (ev.changes.any { it.pressed })
                            }
                        }
                ) {
                    coil.compose.AsyncImage(
                        model = list[i], contentDescription = "Página ${i + 1}", contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                        }
                    )
                }
            }
        }
        AnimatedVisibility(bars, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Fechar") }
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (list != null) Text("Página ${pager.currentPage + 1} de ${list.size}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
