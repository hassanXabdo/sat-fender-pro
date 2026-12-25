package com.satfinder.pro

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

private val BG=Color(0xFF050910)
private val PANEL_TOP=Color(0xFF0C1628)
private val PANEL_BOTTOM=Color(0xFF090F1C)
private val ROW=Color(0xFF0D1628)
private val INPUT=Color(0xFF121C30)
private val BORDER=Color(0xFF1A2740)
private val CYAN=Color(0xFF22D3EE)
private val BLUE=Color(0xFF3B82F6)
private val MUTED=Color(0xFF7B8CA8)
private val GREEN=Color(0xFF22C55E)
private val RED=Color(0xFFEF4444)
private val YELLOW=Color(0xFFEAB308)

val LocalDarkMode = staticCompositionLocalOf { true }

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{SatFinderRoot()}}
}

@Composable
fun SatFinderRoot(){
    val context=androidx.compose.ui.platform.LocalContext.current
    val client=remember{ReceiverClient(context)}
    val scope=rememberCoroutineScope()
    var connected by remember{mutableStateOf(false)}
    var searchingConnection by remember{mutableStateOf(true)}
    var connectionText by remember{mutableStateOf("غير متصل")}
    var foundHost by remember{mutableStateOf<String?>(null)}
    var connectionProgress by remember{mutableIntStateOf(0)}
    var sats by remember{mutableStateOf(listOf<SatelliteRow>())}
    var satIndex by remember{mutableIntStateOf(0)}
    var allTransponders by remember{mutableStateOf(JSONArray())}
    var signal by remember{mutableStateOf(SignalState())}
    var scan by remember{mutableStateOf(false)}
    var scanProgress by remember{mutableFloatStateOf(0f)}
    var results by remember{mutableStateOf(listOf<SearchItem>())}
    var showSettings by remember{mutableStateOf(false)}
    val prefs = remember{context.getSharedPreferences("satfinder_pro", android.content.Context.MODE_PRIVATE)}
    var darkMode by remember{mutableStateOf(prefs.getBoolean("dark", true))}
    var autoEnabled by remember{mutableStateOf(prefs.getBoolean("auto_connect", true))}
    fun setDark(v:Boolean){ darkMode=v; prefs.edit().putBoolean("dark", v).apply() }
    fun setAutoEnabled(v:Boolean){ autoEnabled=v; prefs.edit().putBoolean("auto_connect", v).apply() }
    var freq by remember{mutableStateOf("11938")}
    var sr by remember{mutableStateOf("27500")}
    var pol by remember{mutableStateOf("V")}
    var lnb by remember{mutableStateOf("Universal")}
    var diseqc by remember{mutableStateOf("None")}
    var startFreq by remember{mutableStateOf("10700")}
    var endFreq by remember{mutableStateOf("12750")}
    var stepFreq by remember{mutableStateOf("10")}
    var srMode by remember{mutableStateOf("common")}
    var srs by remember{mutableStateOf("27500,22000,30000,35000,20000,15000,10000,4000,5000,6000,6666,7200,7500,8000,8333,9000,10000,12000,13333,15000,16000,18000,20000")}
    var scanPols by remember{mutableStateOf("H,V")}

    fun applySatJson(a:JSONArray){
        val list=mutableListOf<SatelliteRow>()
        for(i in 0 until a.length()){
            val o=a.optJSONObject(i)?:continue
            val name=o.optString("SatName","Unknown").trim()
            val idx=o.optInt("SatIndex",i)
            val angle=o.optInt("SatAngle",70)
            val dir=o.optInt("SatDir",1)
            list.add(SatelliteRow(name,idx,angle,dir))
        }
        if(list.isNotEmpty()) {
            sats=list
            val n=list.indexOfFirst{it.name.contains("Nilesat",true)||it.name.contains("Ku_NEW",true)}
            satIndex=if(n>=0)n else 0
        }
    }

    LaunchedEffect(Unit){
        var fails=0
        while(true){
            if(connected && scan){ delay(500) }
            else if(!connected && autoEnabled){
                searchingConnection=true
                connectionText="جاري البحث تلقائياً داخل الشبكة…"
                connectionProgress=0
                val h=withContext(Dispatchers.IO){AutoDiscovery.discover(context){connectionProgress=it}}
                if(h!=null && !connected && autoEnabled){
                    val ok=withContext(Dispatchers.IO){
                        val r=client.connect(h)
                        if(r) AutoDiscovery.remember(context,h)
                        r
                    }
                    if(ok){
                        connected=true; searchingConnection=false; foundHost=h; connectionText="متصل • $h"
                        withContext(Dispatchers.IO){
                            applySatJson(client.loadSatellites())
                            val tp=client.loadTransponders()
                            allTransponders=if(tp.length()>0) tp else loadAssetArray(context,"transponders.json")
                        }
                    } else {
                        searchingConnection=false; connectionText="فشل الاتصال بالريسيفر"; delay(1500)
                    }
                } else {
                    searchingConnection=false; connectionText="غير متصل"; delay(1500)
                }
            } else if(!connected && !autoEnabled){
                searchingConnection=false
                delay(800)
            } else {
                val s=withContext(Dispatchers.IO){client.signal()}
                if(s!=null){ signal=s; fails=0 }
                else if(++fails>=3){
                    fails=0
                    val host=foundHost
                    connectionText="إعادة الاتصال…"
                    val ok=host!=null && withContext(Dispatchers.IO){
                        client.disconnect()
                        (1..3).any{ client.connect(host) || run{ Thread.sleep(1500); false } }
                    }
                    if(ok) connectionText="متصل • $host"
                    else { connected=false; foundHost=null; signal=SignalState(); connectionText="انقطع الاتصال" }
                }
                delay(700)
            }
        }
    }

    DisposableEffect(Unit){onDispose{client.disconnect()}}

    val currentSat=sats.getOrNull(satIndex)
    val satKey=currentSat?.let{"${it.angle}_${it.dir}"} ?: "none"
    var saved by remember(satKey){mutableStateOf(ScanStore.load(context,satKey))}
    var tol by remember{mutableIntStateOf(prefs.getInt("tol",3))}
    val currentTps=remember(allTransponders,currentSat?.index,saved){
        val list=mutableListOf<TransponderRow>()
        val wanted=currentSat?.index ?: -1
        for(i in 0 until allTransponders.length()){
            val o=allTransponders.optJSONObject(i) ?: continue
            if(o.optInt("SatIndex",-1)==wanted){
                list.add(TransponderRow(o.optInt("Freq",0),o.optInt("SR",0),if(o.optInt("POL",0)==0)"H" else "V",o.optInt("FEC",0)))
            }
        }
        saved.map{TransponderRow(it.freq,it.sr,it.pol)}+list.filter{t->saved.none{it.freq==t.freq&&it.pol==t.pol}}
    }
    var soundOn by remember{mutableStateOf(prefs.getBoolean("sound",true))}
    SignalBeeper(if(connected) signal.q else 0, soundOn)
    CompositionLocalProvider(LocalDarkMode provides darkMode, androidx.compose.ui.platform.LocalLayoutDirection provides LayoutDirection.Ltr){
    MaterialTheme(colorScheme=if(darkMode) darkColorScheme(background=BG,surface=PANEL_BOTTOM,primary=CYAN) else lightColorScheme(primary=BLUE)){
        Surface(Modifier.fillMaxSize(),color=if(darkMode) BG else Color(0xFFF0F4FA)){
            Column(Modifier.fillMaxSize().padding(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                TopBar(connected,currentSat,if(connected) "متصل • ${foundHost?:""}" else connectionText,darkMode,{setDark(!darkMode)},soundOn,{soundOn=!soundOn;prefs.edit().putBoolean("sound",soundOn).apply()}){showSettings=true}
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    ControlsPanel(
                        Modifier.weight(1.05f),sats,satIndex,{i->
                            satIndex=i
                            val sat=sats.getOrNull(i)
                            if(sat!=null){
                                val first=allTransponders.firstObjectForSatellite(sat.index)
                                if(first!=null){
                                    freq=first.optInt("Freq",freq.toIntOrNull()?:11938).toString()
                                    sr=first.optInt("SR",sr.toIntOrNull()?:27500).toString()
                                    pol=if(first.optInt("POL",0)==0)"H" else "V"
                                }
                            }
                        },currentTps,{t->freq=t.freq.toString();sr=t.sr.toString();pol=t.pol},freq,{freq=it},sr,{sr=it},pol,{pol=it},
                        lnb,{lnb=it},diseqc,{diseqc=it},startFreq,{startFreq=it},endFreq,{endFreq=it},stepFreq,{stepFreq=it},
                        srMode,{m->
                            srMode=m
                            if(m!="custom") srs=when(m){
                                "feeds"->"4000,5000,6000,6666,7200,7500,8000,8333,9000,10000,12000,13333,15000,16000,18000,20000"
                                "full"->"3000,3333,4000,4167,5000,5632,6000,6500,6666,7200,7500,8000,8333,9000,10000,11000,12000,13000,13333,14000,15000,16000,18000,20000,21000,22000,23000,25000,26000,27500,28000,28900,29500,30000,32000,34000,35000,40000,45000"
                                else->"27500,22000,30000,35000,20000,15000,10000,4000,5000,6000,6666,7200,7500,8000,8333,9000,10000,12000,13333,15000,16000,18000,20000"
                            }
                        },
                        srs,{srs=it},scanPols,{scanPols=it},
                        scan,results,scanProgress,
                        onTune={
                            scope.launch(Dispatchers.IO){
                                currentSat?.let{client.tune(freq.toIntOrNull()?:11938,sr.toIntOrNull()?:27500,pol,it.index,it.angle,it.dir,lnb,diseqc)}
                                delay(400)
                                val s=client.signal()
                                withContext(Dispatchers.Main){if(s!=null)signal=s}
                            }
                        },
                        onSearch={
                            if(!connected||scan)return@ControlsPanel
                            val sat=currentSat ?: return@ControlsPanel
                            val key=satKey
                            val known=currentTps
                            scan=true;results=emptyList();scanProgress=0f
                            scope.launch(Dispatchers.IO){
                                client.searchBegin()
                                val a=startFreq.toIntOrNull()?:10700
                                val b=endFreq.toIntOrNull()?:12750
                                val st=(stepFreq.toIntOrNull()?:10).coerceAtLeast(1)
                                val srList=srs.split(",").mapNotNull{it.trim().toIntOrNull()}.ifEmpty{listOf(27500)}
                                val polList=scanPols.split(",").filter{it=="H"||it=="V"}.ifEmpty{listOf("H","V")}
                                val freqs=(minOf(a,b)..maxOf(a,b) step st).toList()
                                val total=freqs.size*srList.size*polList.size
                                var done=0
                                var fails=0
                                var found=emptyList<SearchItem>()
                                var store=ScanStore.load(context,key)
                                loop@ for(f in freqs) for(rate in srList) for(p in polList){
                                    if(!scan) break@loop
                                    client.tune(f,rate,p,sat.index,sat.angle,sat.dir,lnb,diseqc)
                                    delay(550)
                                    var ss=client.signal()
                                    // تأكيد القفل بقراءة ثانية لتجنب بقايا التردد السابق
                                    if(ss?.locked==true){ delay(350); ss=client.signal() }
                                    if(ss==null){
                                        if(++fails>=3){
                                            fails=0
                                            val host=foundHost ?: break@loop
                                            client.disconnect()
                                            if(!client.connect(host)) break@loop
                                            client.searchBegin()
                                        }
                                    } else {
                                        fails=0
                                        withContext(Dispatchers.Main){signal=ss}
                                        if(ss.locked){
                                            val k=known.firstOrNull{it.pol==p&&it.sr==rate&&kotlin.math.abs(it.freq-f)<=tol}
                                            val item=SearchItem(k?.freq?:f,rate,p,ss.q,ss.s,true)
                                            found=ScanStore.merge(found,item,tol)
                                            store=ScanStore.merge(store,item,tol)
                                            ScanStore.save(context,key,store)
                                            withContext(Dispatchers.Main){results=found;if(satKey==key)saved=store}
                                        }
                                    }
                                    done++
                                    withContext(Dispatchers.Main){scanProgress=done.toFloat()/total.coerceAtLeast(1)}
                                }
                                client.searchEnd()
                                withContext(Dispatchers.Main){scan=false}
                            }
                        },
                        onStop={scan=false}
                    )
                    GaugePanel(Modifier.weight(1.4f),signal.q)
                    MetersPanel(Modifier.weight(1f),signal)
                }
                ResultsStrip(saved,results.size,scan,scanProgress,tol,
                    onTol={tol=it.coerceIn(0,10);prefs.edit().putInt("tol",tol).apply()},
                    onClear={saved=emptyList();ScanStore.save(context,satKey,saved)},
                    onResult={r->freq=r.freq.toString();sr=r.sr.toString();pol=r.pol;scope.launch(Dispatchers.IO){currentSat?.let{client.tune(r.freq,r.sr,r.pol,it.index,it.angle,it.dir,lnb,diseqc)}}})
            }
        }
    }
    }
    if(showSettings) ConnectionDialog(
        connected=connected,
        searching=searchingConnection,
        host=foundHost,
        progress=connectionProgress,
        autoEnabled=autoEnabled,
        onClose={showSettings=false},
        onAutoSearch={
            setAutoEnabled(true)
            scope.launch(Dispatchers.IO){
                client.disconnect()
                withContext(Dispatchers.Main){
                    connected=false; foundHost=null; connectionText="جاري البحث تلقائياً…"; showSettings=false
                }
            }
        },
        onDisableAuto={
            setAutoEnabled(false)
            searchingConnection=false
            connectionText="الاتصال اليدوي — أدخل IP من ⚙"
        },
        onDisconnect={
            setAutoEnabled(false)
            scan=false; connected=false; foundHost=null; connectionText="تم قطع الاتصال"
            scope.launch(Dispatchers.IO){client.disconnect()}
        },
        onManualConnect = { ip ->
            if (ip.isBlank()) {
                Toast.makeText(context, "أدخل IP", Toast.LENGTH_SHORT).show()
                return@ConnectionDialog
            }
            setAutoEnabled(false)
            searchingConnection = false
            connectionText = "جاري الاتصال اليدوي بـ $ip …"
            Toast.makeText(context, "اتصال: $ip", Toast.LENGTH_SHORT).show()
            scope.launch(Dispatchers.IO) {
                try {
                    client.disconnect()
                    val ok = client.connect(ip)
                    if (ok) AutoDiscovery.remember(context, ip)
                    val satJson = if (ok) client.loadSatellites() else JSONArray()
                    val tpJson = if (ok) client.loadTransponders() else JSONArray()
                    withContext(Dispatchers.Main) {
                        if (ok) {
                            connected = true
                            foundHost = ip
                            connectionText = "متصل يدوياً • $ip"
                            showSettings = false
                            Toast.makeText(context, "تم الاتصال", Toast.LENGTH_SHORT).show()
                            applySatJson(satJson)
                            allTransponders = if (tpJson.length() > 0) tpJson else loadAssetArray(context, "transponders.json")
                        } else {
                            val err = client.lastError.ifBlank { "timeout / رفض" }
                            connectionText = "فشل $ip — $err"
                            Toast.makeText(context, "فشل: $err", Toast.LENGTH_LONG).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        connectionText = "خطأ: ${e.message}"
                        Toast.makeText(context, "خطأ: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    )
}

data class SatelliteRow(val name:String,val index:Int,val angle:Int,val dir:Int){
    val display:String get()="${name.trim()} ${String.format(Locale.US,"%.1f",angle/10.0)}°${if(dir==1)"W" else "E"}"
}

fun loadAssetArray(context:android.content.Context,name:String):JSONArray {
    return try { JSONArray(context.assets.open(name).bufferedReader().use{it.readText()}) } catch(_:Exception){ JSONArray() }
}

fun JSONArray.firstObjectForSatellite(satIndex:Int):JSONObject? {
    for(i in 0 until length()){
        val o=optJSONObject(i) ?: continue
        if(o.optInt("SatIndex",-1)==satIndex) return o
    }
    return null
}

@Composable
fun Panel(modifier:Modifier,content:@Composable ColumnScope.()->Unit){
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Brush.verticalGradient(listOf(PANEL_TOP,PANEL_BOTTOM)))
        .border(1.dp,BORDER,RoundedCornerShape(12.dp)).padding(6.dp),content=content)
}
@Composable
fun TopBar(connected:Boolean,sat:SatelliteRow?,status:String,darkMode:Boolean,onToggleTheme:()->Unit,soundOn:Boolean,onSound:()->Unit,onSettings:()->Unit){
    Row(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(12.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF0E1A2E),Color(0xFF0A1322))))
        .border(1.dp,BORDER,RoundedCornerShape(12.dp)).padding(horizontal=12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
        Text(sat?.display?:"—",fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=CYAN,modifier=Modifier.weight(1f))
        Row(Modifier.weight(1f),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
            Text("◆",color=CYAN,fontSize=13.sp);Spacer(Modifier.width(4.dp))
            Text("SatFinder ",fontSize=15.sp,fontWeight=FontWeight.Bold);Text("PRO",fontSize=15.sp,fontWeight=FontWeight.Bold,color=BLUE)
        }
        Row(Modifier.weight(1f),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(if(connected)GREEN else RED))
            Spacer(Modifier.width(6.dp));Text(status,fontSize=11.sp,color=if(connected)GREEN else MUTED,maxLines=1)
            Spacer(Modifier.width(5.dp))
            Text(if(darkMode) "☀" else "☾", fontSize=16.sp, modifier=Modifier.padding(horizontal=4.dp).clickable{onToggleTheme()})
            Text(if(soundOn)"🔊" else "🔇",fontSize=16.sp,modifier=Modifier.clickable{onSound()}.padding(horizontal=6.dp))
            IconButton(onClick=onSettings,modifier=Modifier.size(30.dp)){Icon(Icons.Default.Settings,null,tint=Color(0xFFE8EEF8),modifier=Modifier.size(20.dp))}
        }
    }
}

@Composable
fun ControlsPanel(
    modifier:Modifier,sats:List<SatelliteRow>,satIndex:Int,setSat:(Int)->Unit,tps:List<TransponderRow>,setTp:(TransponderRow)->Unit,
    freq:String,setFreq:(String)->Unit,sr:String,setSr:(String)->Unit,pol:String,setPol:(String)->Unit,
    lnb:String,setLnb:(String)->Unit,diseqc:String,setDiseqc:(String)->Unit,
    start:String,setStart:(String)->Unit,end:String,setEnd:(String)->Unit,step:String,setStep:(String)->Unit,
    srMode:String,setSrMode:(String)->Unit,srs:String,setSrs:(String)->Unit,scanPols:String,setScanPols:(String)->Unit,
    scanning:Boolean,results:List<SearchItem>,progress:Float,onTune:()->Unit,onSearch:()->Unit,onStop:()->Unit
){
    Panel(modifier.fillMaxHeight()){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(3.dp)){
            SelectRow("القمر",sats.map{it.display},satIndex,setSat,true)
            FrequencyRow(freq,setFreq,tps,setTp)
            SymbolRateRow(sr,setSr,tps,setTp)
            SelectRow("الاستقطاب",listOf("H (أفقي)","V (عمودي)"),if(pol=="H")0 else 1,{i->setPol(if(i==0)"H" else "V")})
            SelectRow("إعدادات اللان",listOf("Universal","Single","Wideband","C-Band"),listOf("Universal","Single","Wideband","C-Band").indexOf(lnb).coerceAtLeast(0),{i->setLnb(listOf("Universal","Single","Wideband","C-Band")[i])})
            SelectRow("الدايزك",listOf("None","DiSEqC","Port 1","Port 2","Port 3","Port 4"),listOf("None","DiSEqC","Port 1","Port 2","Port 3","Port 4").indexOf(diseqc).coerceAtLeast(0),{i->setDiseqc(listOf("None","DiSEqC","Port 1","Port 2","Port 3","Port 4")[i])})
            NumericRow("من تردد",start,setStart,"MHz",58.dp)
            NumericRow("إلى تردد",end,setEnd,"MHz",58.dp)
            NumericRow("خطوة",step,setStep,"MHz",58.dp)
            SelectRow("نمط SR",listOf("فيدات (منخفض)","شائع + فيدات","شامل (أبطأ)","مخصص"),listOf("feeds","common","full","custom").indexOf(srMode).coerceAtLeast(0),{i->setSrMode(listOf("feeds","common","full","custom")[i])})
            TextRow("SR",srs,setSrs)
            SelectRow("الاستقطاب",listOf("H و V","H فقط","V فقط"),listOf("H,V","H","V").indexOf(scanPols).coerceAtLeast(0),{i->setScanPols(listOf("H,V","H","V")[i])})
            Spacer(Modifier.weight(1f,false))
            Column(verticalArrangement=Arrangement.spacedBy(4.dp),modifier=Modifier.padding(top=1.dp)){
                ActionButton("ضبط ومراقبة",BLUE,true,onTune)
                if(scanning) ActionButton("إيقاف",Color(0x337F1D1D),false,onStop,border=Color(0xFF7F1D1D),textColor=Color(0xFFFCA5A5))
                else ActionButton("مسح الترددات 402",Color(0xFF0891B2),true,onSearch)
            }
        }
    }
}


@Composable
fun VisibleInput(
    value: String,
    onChange: (String) -> Unit,
    mod: Modifier = Modifier,
    numeric: Boolean = true,
) {
    val dark = LocalDarkMode.current
    val bg = if (dark) Color(0xFF1E2A40) else Color(0xFFFFFFFF)
    val fg = if (dark) Color(0xFFFFF8E7) else Color(0xFF0A1322)
    val borderCol = if (dark) Color(0xFF22D3EE) else Color(0xFF1565C0)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text
        ),
        modifier = mod
            .height(34.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, borderCol, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 7.dp),
    )
}

@Composable
fun FrequencyRow(value:String,set:(String)->Unit,tps:List<TransponderRow>,onSelect:(TransponderRow)->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ROW).padding(horizontal=6.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
        Text("التردد",Modifier.weight(1f),fontSize=10.sp,color=Color(0xFF9AA8BC),maxLines=1)
        VisibleInput(value, set, mod = Modifier.width(58.dp))
        Text("MHz",fontSize=9.sp,color=MUTED)
        if(tps.isNotEmpty()) TransponderMenu(tps,onSelect)
    }
}

@Composable
fun SymbolRateRow(value:String,set:(String)->Unit,tps:List<TransponderRow>,onSelect:(TransponderRow)->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ROW).padding(horizontal=6.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
        Text("معدل الترميز",Modifier.weight(1f),fontSize=10.sp,color=Color(0xFF9AA8BC),maxLines=1)
        VisibleInput(value, set, mod = Modifier.width(58.dp))
        Text("KS/s",fontSize=9.sp,color=MUTED)
        if(tps.isNotEmpty()) TransponderMenu(tps,onSelect)
    }
}

@Composable
fun TransponderMenu(tps:List<TransponderRow>,onSelect:(TransponderRow)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Box{
        Button(onClick={expanded=true},modifier=Modifier.size(width=34.dp,height=30.dp),contentPadding=PaddingValues(0.dp),shape=RoundedCornerShape(6.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF17304D),contentColor=CYAN)){Text("▼",fontSize=10.sp)}
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
            tps.forEach{tp->DropdownMenuItem(text={Text("${tp.freq} / ${tp.sr} ${tp.pol}",fontSize=11.sp)},onClick={onSelect(tp);expanded=false})}
        }
    }
}

@Composable
fun NumericRow(label:String,value:String,set:(String)->Unit,unit:String,width:Dp){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ROW).padding(horizontal=6.dp,vertical=5.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
        Text(label,Modifier.weight(1f),fontSize=10.sp,color=Color(0xFF9AA8BC),maxLines=1)
        VisibleInput(value, set, mod = Modifier.width(width))
        Text(unit,fontSize=9.sp,color=MUTED)
    }
}
@Composable
fun TextRow(label:String,value:String,set:(String)->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ROW).padding(horizontal=6.dp,vertical=5.dp),
        verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.width(45.dp),fontSize=10.sp,color=Color(0xFF9AA8BC))
        VisibleInput(value, set, mod = Modifier.weight(1f).height(38.dp), numeric = false)
    }
}
@Composable
fun SelectRow(label:String,items:List<String>,selected:Int,onSelect:(Int)->Unit,full:Boolean=false){
    var expanded by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .background(if(full)Brush.horizontalGradient(listOf(Color(0x3322D3EE),Color.Transparent)) else SolidColor(ROW))
        .then(if(full)Modifier.border(1.dp,Color(0x4022D3EE),RoundedCornerShape(8.dp)) else Modifier)
        .padding(horizontal=6.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        if(label.isNotEmpty()) Text(label,Modifier.weight(1f),fontSize=10.sp,color=Color(0xFF9AA8BC),maxLines=1)
        else Spacer(Modifier.weight(1f))
        Box{
            Button(onClick={expanded=true},modifier=Modifier.height(30.dp),
                contentPadding=PaddingValues(horizontal=7.dp,vertical=0.dp),shape=RoundedCornerShape(6.dp),
                colors=ButtonDefaults.buttonColors(containerColor=INPUT,contentColor=Color.White)){
                Text(items.getOrElse(selected){items.firstOrNull()?:""},fontSize=10.sp,maxLines=1)
            }
            DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                items.forEachIndexed{i,item->DropdownMenuItem(text={Text(item,fontSize=11.sp)},onClick={onSelect(i);expanded=false})}
            }
        }
    }
}
@Composable
fun ActionButton(label:String,color:Color,filled:Boolean,onClick:()->Unit,border:Color=Color.Transparent,textColor:Color=Color.White){
    Button(onClick=onClick,modifier=Modifier.fillMaxWidth().height(38.dp),
        shape=RoundedCornerShape(9.dp),border=if(border!=Color.Transparent) BorderStroke(1.dp,border) else null,
        colors=ButtonDefaults.buttonColors(containerColor=color,contentColor=textColor),contentPadding=PaddingValues(4.dp)){
        Text(label,fontSize=11.sp,fontWeight=FontWeight.Bold)
    }
}

@Composable
fun GaugePanel(modifier:Modifier,q:Int){
    val v by androidx.compose.animation.core.animateFloatAsState(q.coerceIn(0,100)/100f,label="q")
    val color=when{q>=50->GREEN;q>=25->YELLOW;else->RED}
    Panel(modifier.fillMaxHeight()){
        BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
            val size=minOf(maxWidth,maxHeight)
            Canvas(Modifier.size(size)){
                val w=this.size.width
                val stroke=w*0.07f
                val pad=w*0.11f
                val arc=Size(w-2*pad,w-2*pad)
                for(i in 0..45){
                    rotate(135f+i*6f){
                        drawLine(Color(0xFF64748B),Offset(center.x+w*0.44f,center.y),Offset(center.x+w*(if(i%5==0)0.495f else 0.47f),center.y),2.dp.toPx())
                    }
                }
                drawArc(Color(0xFF1B2844),135f,270f,false,Offset(pad,pad),arc,style=Stroke(stroke,cap=StrokeCap.Round))
                // التدرج يبدأ من بداية القوس
                rotate(120f){
                    val grad=Brush.sweepGradient(0f to RED,0.2f to Color(0xFFF97316),0.4f to YELLOW,0.55f to GREEN,0.8f to CYAN,1f to RED)
                    drawArc(color.copy(alpha=0.18f),15f,270f*v,false,Offset(pad,pad),arc,style=Stroke(stroke*1.7f,cap=StrokeCap.Round))
                    drawArc(grad,15f,270f*v,false,Offset(pad,pad),arc,style=Stroke(stroke,cap=StrokeCap.Round))
                }
            }
            Column(horizontalAlignment=Alignment.CenterHorizontally){
                Text("$q%",fontSize=clampGauge(size),fontWeight=FontWeight.ExtraBold,color=color)
                Text("جودة الإشارة",fontSize=12.sp,color=MUTED)
                Surface(shape=RoundedCornerShape(20.dp),color=color.copy(alpha=0.12f),border=BorderStroke(1.dp,color)){
                    Text(if(q>10)"🔒 مستقر • LOCKED" else "🔓 NO LOCK",fontSize=11.sp,fontWeight=FontWeight.Bold,color=color,modifier=Modifier.padding(horizontal=12.dp,vertical=4.dp))
                }
            }
        }
    }
}
@Composable fun clampGauge(size:Dp)=when{size<180.dp->30.sp;size<230.dp->42.sp;else->58.sp}

@Composable
fun MetersPanel(modifier:Modifier,signal:SignalState){
    Panel(modifier.fillMaxHeight()){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            MeterCard("قوة الإشارة (S)","${signal.s}%",signal.s,CYAN)
            MeterCard("جودة الإشارة (Q)","${signal.q}%",signal.q,GREEN)
            MeterCard("SNR تقديري",if(signal.q>0)String.format(Locale.US,"≈ %.1f dB",signal.q*0.18) else "—",signal.q,Color(0xFFA78BFA))
        }
    }
}
@Composable
fun MeterCard(name:String,value:String,pct:Int,color:Color){
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x47000000))
        .border(1.dp,BORDER,RoundedCornerShape(10.dp)).padding(8.dp)){
        Row(Modifier.fillMaxWidth()){
            Text(name,Modifier.weight(1f),fontSize=11.sp,color=MUTED)
            Text(value,fontSize=14.sp,fontWeight=FontWeight.Bold,color=color)
        }
        Spacer(Modifier.height(5.dp))
        Canvas(Modifier.fillMaxWidth().height(12.dp)){
            val cell=size.width/25
            for(i in 0 until 25) drawRect(if(i*4<pct)color else Color(0xFF1B2844),Offset(i*cell,0f),Size(cell*0.75f,size.height))
        }
    }
}
@Composable
fun ResultsStrip(saved:List<SearchItem>,newCount:Int,scanning:Boolean,progress:Float,tol:Int,onTol:(Int)->Unit,onClear:()->Unit,onResult:(SearchItem)->Unit){
    Panel(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("المحفوظة: ${saved.size}"+if(scanning)" • جاري المسح ${(progress*100).roundToInt()}% • وجدنا $newCount" else "",Modifier.weight(1f),fontSize=11.sp,color=CYAN)
            Text("−",fontSize=18.sp,color=CYAN,modifier=Modifier.clickable{onTol(tol-1)}.padding(horizontal=10.dp))
            Text("دمج ±$tol MHz",fontSize=11.sp,color=MUTED)
            Text("+",fontSize=18.sp,color=CYAN,modifier=Modifier.clickable{onTol(tol+1)}.padding(horizontal=10.dp))
            if(!scanning) Text("مسح القائمة",fontSize=11.sp,color=RED,modifier=Modifier.clickable{onClear()}.padding(horizontal=6.dp))
        }
        if(scanning) LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth())
        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.padding(top=4.dp)){
            items(saved){r->
                Text("${r.freq} ${r.pol} ${r.sr} • ${r.q}%",fontSize=11.sp,color=Color.White,
                    modifier=Modifier.clip(RoundedCornerShape(6.dp)).background(INPUT).clickable{onResult(r)}.padding(horizontal=8.dp,vertical=6.dp))
            }
        }
    }
}
@Composable
fun ConnectionDialog(
    connected:Boolean,
    searching:Boolean,
    host:String?,
    progress:Int,
    autoEnabled:Boolean,
    onClose:()->Unit,
    onAutoSearch:()->Unit,
    onDisableAuto:()->Unit,
    onDisconnect:()->Unit,
    onManualConnect:(String)->Unit
){
    var manualIp by remember{mutableStateOf(host ?: "192.168.1.8")}
    var busy by remember{mutableStateOf(false)}
    var statusMsg by remember{mutableStateOf("")}
    val dark = LocalDarkMode.current
    val titleColor = if(dark) Color.White else Color(0xFF0A1322)
    AlertDialog(
        onDismissRequest=onClose,
        containerColor=if(dark) Color(0xFF0E1A2E) else Color(0xFFF5F7FA),
        title={Text("الاتصال بالرسيفر", fontSize=15.sp, color=titleColor)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp), modifier=Modifier.fillMaxWidth()){
                Text("① اتصال تلقائي", fontSize=13.sp, fontWeight=FontWeight.Bold, color=CYAN)
                Text(
                    when {
                        searching -> "جاري البحث على الشبكة…"
                        connected && autoEnabled -> "متصل تلقائياً: ${host ?: ""}"
                        autoEnabled -> "التلقائي مفعّل"
                        else -> "التلقائي متوقف"
                    },
                    fontSize=11.sp, color=MUTED
                )
                if(searching) LinearProgressIndicator(progress={progress/254f}, modifier=Modifier.fillMaxWidth())
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick=onAutoSearch, colors=ButtonDefaults.buttonColors(containerColor=BLUE)){
                        Text("بحث تلقائي", color=Color.White)
                    }
                    OutlinedButton(onClick=onDisableAuto){
                        Text(if(autoEnabled) "إيقاف التلقائي" else "متوقف")
                    }
                }

                Text("② اتصال يدوي (منفصل)", fontSize=13.sp, fontWeight=FontWeight.Bold, color=CYAN)
                Text("أدخل IP الرسيفر ثم اضغط الزر", fontSize=11.sp, color=MUTED)
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("IP") },
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color.White,
                        focusedContainerColor = Color(0xFF1E2A40),
                        unfocusedContainerColor = Color(0xFF1E2A40),
                        focusedBorderColor = Color(0xFF22D3EE),
                        unfocusedBorderColor = Color(0xFF3A4A65),
                        focusedLabelColor = CYAN,
                        unfocusedLabelColor = MUTED,
                    )
                )
                Button(
                    onClick = {
                        val ip = manualIp.trim()
                        if (ip.isEmpty()) {
                            statusMsg = "اكتب عنوان IP"
                            return@Button
                        }
                        busy = true
                        statusMsg = "جاري الاتصال بـ $ip …"
                        onManualConnect(ip)
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490))
                ){ Text(if (busy) "جارٍ…" else "اتصال يدوي الآن", color = Color.White) }

                if (statusMsg.isNotEmpty()) Text(statusMsg, fontSize = 12.sp, color = YELLOW)
                if (connected) Text("متصل • ${host ?: ""} • 20000", fontSize = 11.sp, color = GREEN)
            }
        },
        confirmButton={
            if(connected) OutlinedButton(onClick=onDisconnect){ Text("قطع الاتصال") }
            else OutlinedButton(onClick=onClose){ Text("إغلاق") }
        },
        dismissButton={}
    )
}

