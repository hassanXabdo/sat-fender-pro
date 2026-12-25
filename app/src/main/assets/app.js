const API="";
const NativeAPI={
  status:()=>JSON.parse(AndroidBridge.status()),
  connect:()=>{AndroidBridge.connect(); return {connected:false,starting:true};},
  disconnect:()=>{AndroidBridge.disconnect(); return {};},
  satellites:()=>JSON.parse(AndroidBridge.satellites()),
  transponders:()=>JSON.parse(AndroidBridge.transponders()),
  signal:()=>JSON.parse(AndroidBridge.signal()),
  tune:o=>{AndroidBridge.tune(JSON.stringify(o)); return {started:true};},
  searchStart:o=>{AndroidBridge.searchStart(JSON.stringify(o)); return {started:true};},
  searchStatus:()=>JSON.parse(AndroidBridge.searchStatus()),
  searchStop:()=>{AndroidBridge.searchStop(); return {}}
};
let connected=false,signalTimer=null,searchTimer=null,satellites=[],searching=false;
const SR_PRESETS={
  common:'27500,22000,30000,35000,20000,15000,10000,4000,5000,6000,6666,7200,7500,8000,8333,9000,10000,12000,13333,15000,16000,18000,20000',
  feeds:'4000,5000,6000,6666,7200,7500,8000,8333,9000,10000,12000,13333,15000,16000,18000,20000',
  full:'3000,3333,4000,4167,5000,5632,6000,6500,6666,7200,7500,8000,8333,9000,10000,11000,12000,13000,13333,14000,15000,16000,18000,20000,21000,22000,23000,25000,26000,27500,28000,28900,29500,30000,32000,34000,35000,40000,45000'
};
const $=id=>document.getElementById(id);

function setConnected(state,info={}){
  connected=state;
  $("connDot").classList.toggle("on",state);
  $("connLabel").textContent=state?"متصل":"غير متصل";
  if(state&&info.device&&info.device.ProductName){
    $("deviceInfo").textContent=`${info.device.ProductName} • v${info.device.SoftwareVersion||"?"} • ${info.satellites_count||0} قمر`;
  }else if(!state)$("deviceInfo").textContent="";
}

$("btnSettings").onclick=()=>$("connModal").classList.remove("hidden");
$("connArea").onclick=()=>$("connModal").classList.remove("hidden");
$("btnCloseModal").onclick=()=>$("connModal").classList.add("hidden");

$("btnConnect").onclick=async()=>{
  $("btnConnect").disabled=true;
  try{
    NativeAPI.connect();
    const wait=()=>{const st=NativeAPI.status();setConnected(!!st.connected,st);if(st.connected){loadSatellites();startSignalPolling();$("connModal").classList.add("hidden");$("btnConnect").disabled=false;}else setTimeout(wait,500);};
    wait();
  }catch(e){alert("خطأ: "+e.message);$("btnConnect").disabled=false;}
};
$("btnDisconnect").onclick=async()=>{
  stopSignalPolling();NativeAPI.disconnect();setConnected(false);
};

async function loadSatellites(){
  try{
    satellites=NativeAPI.satellites();
    const sel=$("satSelect");sel.innerHTML="";
    satellites.forEach((s,i)=>{
      const o=document.createElement("option");
      o.value=s.SatIndex??i;
      const name=(s.SatName||"").trim();
      const ang=s.display_angle!=null?Number(s.display_angle).toFixed(1):((s.SatAngle||0)/10).toFixed(1);
      const dir=s.SatDir===1?"W":"E";
      o.textContent=`${name} ${ang}°${dir}`;
      sel.appendChild(o);
    });
    const p=satellites.findIndex(s=>(s.SatName||"").includes("Nilesat")||(s.SatName||"").includes("Ku_NEW"));
    if(p>=0)sel.selectedIndex=p;
    updateSatChip();
  }catch(e){console.error(e);}
}
function updateSatChip(){
  const i=$("satSelect").selectedIndex;
  if(i<0||!satellites[i])return;
  const s=satellites[i];
  const name=(s.SatName||"—").trim();
  const ang=s.display_angle!=null?Number(s.display_angle).toFixed(1):((s.SatAngle||0)/10).toFixed(1);
  $("topSatName").textContent=`${name} ${ang}°${s.SatDir===1?"W":"E"}`;
}
$("satSelect").onchange=updateSatChip;

function currentSat(){
  const sat_index=parseInt($("satSelect").value)||0;
  const sat=satellites.find(s=>String(s.SatIndex)===String(sat_index))||satellites[$("satSelect").selectedIndex]||{};
  return{sat_index,sat_angle:sat.SatAngle||70,sat_direction:sat.SatDir!=null?sat.SatDir:1};
}

function setGauge(q){
  q=Math.min(100,Math.max(0,q));
  const max=414.7;
  $("gaugeArc").style.strokeDasharray=max+" 553";
  $("gaugeArc").style.strokeDashoffset=String(max-(q/100)*max);
  $("qValue").textContent=Math.round(q)+"%";
  $("qValue").style.color=q>=50?"#22c55e":q>=25?"#eab308":"#ef4444";
  const locked=q>15;
  $("lockBadge").className="glock "+(locked?"locked":"unlocked");
  $("lockBadge").textContent=locked?"🔒 LOCKED":"🔓 NO LOCK";
}
function updateMeters(sig){
  const q=Math.min(100,Math.max(0,sig.q||0));
  const s=Math.min(100,Math.max(0,sig.s||0));
  setGauge(q);
  $("sVal").textContent=s+"%";$("sBar").style.width=s+"%";
  const snr=q>0?(q/100*18).toFixed(1):null;
  $("snrVal").textContent=snr?snr+" dB":"— dB";$("snrBar").style.width=Math.min(100,q*1.05)+"%";
  $("berVal").textContent=q>40?"0.0000":q>15?"1e-4":"—";$("berBar").style.width=q>40?"92%":q>15?"35%":"5%";
  $("agcVal").textContent=s>0?s+"%":"—";$("agcBar").style.width=s+"%";
}
function startSignalPolling(){
  stopSignalPolling();
  signalTimer=setInterval(async()=>{
    if(searching)return;
    try{updateMeters(NativeAPI.signal());}catch(e){}
  },700);
}
function stopSignalPolling(){if(signalTimer)clearInterval(signalTimer);signalTimer=null;}

$("btnTune").onclick=async()=>{
  const sat=currentSat();
  $("btnTune").disabled=true;
  try{
    NativeAPI.tune({
      freq:parseInt($("freqInput").value)||11938, sr:parseInt($("srInput").value)||27500, pol:$("polSelect").value||"V",
      sat_index:sat.sat_index,sat_angle:sat.sat_angle,sat_direction:sat.sat_direction,
      lnb_type:$("lnbType").value,diseqc:$("diseqc").value
    });
  }catch(e){console.error(e);}
  finally{$("btnTune").disabled=false;}
};

function setSearchUI(on){
  searching=on;
  $("resultsBlock").classList.toggle("hidden",!on);
  $("btnStop").classList.toggle("hidden",!on);
  $("btnSearch").classList.toggle("hidden",on);
}

$("btnSearch").onclick=async()=>{
  if(!connected){$("connModal").classList.remove("hidden");return;}
  const sat=currentSat();
  const body={
    type:"freq_scan_402",
    freq:parseInt($("freqInput").value)||11938,
    sr:parseInt($("srInput").value)||27500,
    pol:$("polSelect").value||"H",
    sat_index:sat.sat_index,sat_angle:sat.sat_angle,sat_direction:sat.sat_direction,
    lnb_type:$("lnbType").value,diseqc:$("diseqc").value,
    start_freq:parseInt($("startFreq").value)||10700,
    end_freq:parseInt($("endFreq").value)||12750,
    step:parseInt($("stepFreq").value)||10,
    srs:$("srsInput").value||"27500,22000,30000,35000",
    pols:$("scanPols").value||"H,V",
    min_q:15,
    settle:0.55
  };
  try{
    const data=NativeAPI.searchStart(body);
    setSearchUI(true);
    $("resultsList").innerHTML="";
    $("foundCount").textContent="0";
    $("progFill").style.width="0%";
    $("progText").textContent="0%";
    startSearchPolling();
  }catch(e){alert("فشل البحث: "+e.message);}
};

$("btnStop").onclick=async()=>{
  NativeAPI.searchStop();
  stopSearchPolling();setSearchUI(false);
};

function startSearchPolling(){
  stopSearchPolling();
  searchTimer=setInterval(async()=>{
    try{
      const st=NativeAPI.searchStatus();
      $("progFill").style.width=(st.progress||0)+"%";
      $("progText").textContent=(st.progress||0)+"%";
      $("foundCount").textContent=(st.found||[]).length;
      renderResults(st.found||[]);
      if(st.found&&st.found[0])updateMeters(st.found[0]);
      if(!st.running&&(st.progress||0)>=100){
        stopSearchPolling();
        $("btnStop").classList.add("hidden");
        $("btnSearch").classList.remove("hidden");
        searching=false;
      }
    }catch(e){}
  },500);
}
function stopSearchPolling(){if(searchTimer)clearInterval(searchTimer);searchTimer=null;}

function renderResults(list){
  const box=$("resultsList");
  if(!list.length){box.innerHTML='<div style="text-align:center;color:#7b8ca8;padding:8px;font-size:11px">جاري مسح الترددات (402)...</div>';return;}
  box.innerHTML=list.slice().sort((a,b)=>(b.q||0)-(a.q||0)).map(r=>`
    <div class="ritem" onclick="applyResult(${r.freq},'${r.pol||"H"}',${r.sr||27500})">
      <div><div class="f">${r.freq} MHz</div><div class="m">${r.pol||"H"} • ${r.sr||27500}</div></div>
      <div class="q">Q ${r.q||0}%<div class="m">S ${r.s||0}%</div></div>
    </div>`).join("");
}
window.applyResult=function(freq,pol,sr){
  $("freqInput").value=freq;$("srInput").value=sr;$("polSelect").value=pol;$("btnTune").click();
};
document.addEventListener("change",e=>{
  if(e.target&&e.target.id==="srMode"){
    const m=e.target.value;
    if(m!=="custom"&&SR_PRESETS[m])$("srsInput").value=SR_PRESETS[m];
  }
});
function startAutoConnectionMonitor(){
  let was=false;
  setInterval(()=>{
    try{
      const st=NativeAPI.status();
      if(st.connected){
        setConnected(true,st);
        if(!was){was=true;loadSatellites();startSignalPolling();}
      }else{
        if(was){was=false;setConnected(false);stopSignalPolling();}
        // Never start another discovery/login while one is already running.
        // Starting multiple logins was causing the receiver socket to be
        // repeatedly closed and recreated, which also stopped signal 403.
        if(!st.connecting) AndroidBridge.autoConnect();
      }
    }catch(e){}
  },700);
}
window.addEventListener("load",()=>{setGauge(0);startAutoConnectionMonitor();setTimeout(()=>NativeAPI.connect(),350);});
