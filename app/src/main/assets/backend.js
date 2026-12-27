/* The app's "server": library storage, soundgasm page reading, search, and catalog. */
const waiting=new Map();let nextId=0;
const native=(method,...args)=>new Promise((ok,fail)=>{const id=++nextId;waiting.set(id,{ok,fail});Android[method](id,...args)});
window.__reply=(id,good,data)=>{const w=waiting.get(id);if(!w)return;waiting.delete(id);good?w.ok(data):w.fail(Error(data))};

const BLOCKED=/\b(loli\w*|shota\w*|under\s?age\w*|pre-?teens?|child(ren)?|kids?|minors?|(1[0-7]|[1-9])\s?(yo|y\/o|years?[\s-]old))\b/i;
const TRACK=/^https:\/\/soundgasm\.net\/u\/[A-Za-z0-9_-]+\/[^\/?#\s]+$/;
const MEDIA=/https:\/\/(?:media\.)?soundgasm\.net\/sounds\/[A-Za-z0-9]+\.(?:m4a|mp3)/;

/* library: kept in IndexedDB */
const idb=new Promise((ok,fail)=>{const r=indexedDB.open("myaudio",1);r.onupgradeneeded=()=>r.result.createObjectStore("kv");r.onsuccess=()=>ok(r.result);r.onerror=()=>fail(r.error)});
let library=null;
const ready=idb.then(db=>new Promise((ok,fail)=>{const r=db.transaction("kv").objectStore("kv").get("tracks");r.onsuccess=()=>{library=r.result||[];ok()};r.onerror=()=>fail(r.error)}));
const store=async()=>{const db=await idb;return new Promise((ok,fail)=>{const t=db.transaction("kv","readwrite");t.objectStore("kv").put(library,"tracks");t.oncomplete=ok;t.onerror=()=>fail(t.error)})};

/* ═══════ Catalog: Content Sources (Cloudflare Pages) ═══════ */
const CATALOG_TTL=24*60*60*1000; /* 24h cache */
const DEFAULT_SOURCE={url:"https://soundgasm-catalog.pages.dev",name:"Default Catalog",enabled:true};
const getSources=()=>{try{return JSON.parse(localStorage.getItem("sources"))||[DEFAULT_SOURCE]}catch{return[DEFAULT_SOURCE]}};
const saveSources=s=>{try{localStorage.setItem("sources",JSON.stringify(s))}catch{}};

/* IDB-backed catalog cache with TTL */
async function cacheGet(key){
  const db=await idb;
  return new Promise(ok=>{const r=db.transaction("kv").objectStore("kv").get("cat:"+key);r.onsuccess=()=>ok(r.result);r.onerror=()=>ok(null)});
}
async function cachePut(key,data){
  const db=await idb;
  return new Promise((ok,fail)=>{const t=db.transaction("kv","readwrite");t.objectStore("kv").put({data,ts:Date.now()},"cat:"+key);t.oncomplete=ok;t.onerror=()=>fail(t.error)});
}

/* Fetch a catalog JSON endpoint from all enabled sources, with 24h IDB cache */
async function catalogFetch(endpoint){
  const cached=await cacheGet(endpoint);
  if(cached&&Date.now()-cached.ts<CATALOG_TTL)return cached.data;
  const sources=getSources().filter(s=>s.enabled);
  let result=null;
  for(const src of sources){
    try{
      const url=src.url.replace(/\/+$/,"")+"/"+endpoint;
      const resp=await fetch(url);if(!resp.ok)continue;
      const data=await resp.json();
      if(!result)result=data;
      else if(data.tracks)result.tracks=[...result.tracks,...data.tracks];
      else if(data.creators)result.creators=[...result.creators,...data.creators];
    }catch{}
  }
  if(result)await cachePut(endpoint,result);
  return result||cached?.data||{tracks:[],creators:[]};
}

/* Search across cached catalog tracks */
async function catalogSearch(q){
  q=q.trim();if(!q)return[];
  const endpoints=["hot.json","new.json","featured.json"];
  const all=[];
  for(const ep of endpoints){
    try{const data=await catalogFetch(ep);if(data.tracks)all.push(...data.tracks)}catch{}
  }
  const seen=new Set();
  const unique=all.filter(t=>{if(seen.has(t.url))return false;seen.add(t.url);return true});
  const ok=matches(q);
  return unique.filter(t=>ok(t)).map(t=>({...t,catalog:true}));
}

/* Best-effort catalog submission (fire-and-forget) */
async function catalogSubmitBestEffort(name){
  const sources=getSources().filter(s=>s.enabled);
  for(const src of sources){
    try{
      await fetch(src.url.replace(/\/+$/,"")+"/api/submit",{
        method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({creator:name})
      });break;
    }catch{}
  }
}

/* Submit a creator to the catalog (best-effort) + add locally — accepts URLs too */
async function submitCreator(value){
  value=value.trim().replace(/\/+$/,"");
  const name=value.includes("/u/")?value.split("/u/").pop().split("/")[0]:value;
  if(!/^[A-Za-z0-9_-]{1,40}$/.test(name))throw Error("Invalid creator name or link");
  const localResult=await indexArtist(name);
  catalogSubmitBestEffort(name);
  return localResult;
}

/* Clear all catalog cache entries from IDB */
async function clearCatalogCache(){
  const db=await idb;
  return new Promise((ok,fail)=>{
    const t=db.transaction("kv","readwrite"),s=t.objectStore("kv"),r=s.openCursor();
    r.onsuccess=()=>{const c=r.result;if(!c)return;
      if(typeof c.key==="string"&&c.key.startsWith("cat:"))c.delete();
      c.continue()};
    t.oncomplete=ok;t.onerror=()=>fail(t.error);
  });
}
/* ═══════ End Catalog ═══════ */

const slugTitle=s=>{try{s=decodeURIComponent(s)}catch{}return s.replace(/[-_]+/g," ").trim()};
const cleanUrl=u=>u.trim().split(/[?#]/)[0].replace(/\/+$/,"").replace(/^(?:https?:\/\/)?(?:www\.)?soundgasm\.net\//,"https://soundgasm.net/");

/* words, "exact phrase", -exclude, word*, OR */
function matches(q){
  const groups=[[]],no=[];
  for(const m of q.matchAll(/(-?)(?:"([^"]+)"|(\S+))/g)){
    let [,neg,phrase,word]=m;
    if(word==="OR"&&!neg){groups.push([]);continue}
    const term=(phrase||word.replace(/\*$/,"")).toLowerCase();
    if(!/[\p{L}\p{N}]/u.test(term))continue;
    const start=new RegExp("(^|[^\\p{L}\\p{N}])"+term.replace(/[.*+?^${}()|[\]\\]/g,"\\$&"),"u");
    (neg?no:groups[groups.length-1]).push(start);
  }
  const any=groups.filter(g=>g.length);
  return t=>{const text=(t.artist+" "+t.title+" "+(t.descr||"")).toLowerCase();
    return !no.some(r=>r.test(text))&&(!any.length||any.some(g=>g.every(r=>r.test(text))))};
}

async function indexArtist(name){
  const old=library.find(t=>t.artist.toLowerCase()===name.toLowerCase());if(old)name=old.artist;
  const doc=new DOMParser().parseFromString(await native("fetch",`https://soundgasm.net/u/${name}/`),"text/html");
  const found=[],seen=new Set();let last=null;
  for(const n of doc.querySelectorAll("a[href],.soundDescription")){
    if(n.classList.contains("soundDescription")){if(last)last.descr=n.textContent.trim();continue}
    const m=n.getAttribute("href").match(/^(?:https?:\/\/soundgasm\.net)?\/u\/([^\/]+)\/([^\/?#]+)\/?$/);
    if(!m||m[1].toLowerCase()!==name.toLowerCase())continue;
    const url=`https://soundgasm.net/u/${name}/${m[2]}`;if(seen.has(url))continue;seen.add(url);
    found.push(last={url,artist:name,title:n.textContent.trim()||slugTitle(m[2]),descr:""});
  }
  if(!found.length)throw Error("No tracks found (wrong name, or the site layout changed)");
  library=library.filter(t=>t.artist!==name).concat(found);await store();
  return {artist:name,count:found.length};
}

async function addTrack(t){
  if(library.some(x=>x.url===t.url))return false;
  library.push({url:t.url,artist:t.url.split("/u/")[1].split("/")[0],title:t.title,descr:t.descr||""});await store();return true;
}

async function add(value){
  const link=cleanUrl(value);
  if(TRACK.test(link)){await addTrack({url:link,title:slugTitle(link.split("/").pop())});return {artist:link.split("/u/")[1].split("/")[0],count:1}}
  const name=value.trim().replace(/\/+$/,"").split("/u/").pop().split("/")[0];
  if(!/^[A-Za-z0-9_-]{1,40}$/.test(name))throw Error("Enter a creator name, profile link or track link");
  const result=await indexArtist(name);
  catalogSubmitBestEffort(name);
  return result;
}

async function webSearch(q,page){
  q=q.trim();if(!q)return [];
  if(localStorage.getItem("contentFilter")!=="off"&&BLOCKED.test(q))throw Error("That search is not allowed");
  const out=[],seen=new Set();
  const raw=page&&page>1?await native("searchPage",q,String(page)):await native("search",q);
  for(const r of JSON.parse(raw)){
    const url=cleanUrl(r.url);if(!TRACK.test(url)||seen.has(url))continue;seen.add(url);
    const [artist,slug]=url.split("/u/")[1].split("/");
    let title=r.title.trim();if(!title||/soundgasm/i.test(title))title=slugTitle(slug);
    if(localStorage.getItem("contentFilter")!=="off"&&BLOCKED.test([title,r.descr,slugTitle(slug)].join(" ")))continue;
    out.push({url,artist,title,descr:r.descr.trim(),web:true});
  }
  return out;
}

async function api(path,body){
  await ready;
  const u=new URL(path,"https://app.invalid"),p=u.pathname,q=k=>u.searchParams.get(k)||"";
  if(p==="/api/search"){const ok=matches(q("q")),a=q("artist");return library.filter(t=>(!a||t.artist===a)&&ok(t))}
  if(p==="/api/artists"){const n={};library.forEach(t=>n[t.artist]=(n[t.artist]||0)+1);return Object.keys(n).sort((a,b)=>a.localeCompare(b)).map(artist=>({artist,n:n[artist]}))}
  if(p==="/api/stream"){const url=q("url");if(!TRACK.test(url))throw Error("Bad track link");
    const m=(await native("fetch",url)).match(MEDIA);if(!m)throw Error("No audio found on that page");return {src:m[0]}}
  if(p==="/api/web")return webSearch(q("q"));
  if(p==="/api/web/more")return webSearch(q("q"),parseInt(q("page"))||2);
  if(p==="/api/add")return add(body.artist);
  if(p==="/api/save"){if(!TRACK.test(body.url))throw Error("Bad track link");return {added:await addTrack(body)}}
  if(p==="/api/unsave"){library=library.filter(t=>t.url!==body.url);await store();return {ok:true}}
  if(p==="/api/remove"){library=library.filter(t=>t.artist!==body.artist);await store();return {ok:true}}
  /* Catalog API */
  if(p==="/api/catalog/featured")return catalogFetch("featured.json");
  if(p==="/api/catalog/hot")return catalogFetch("hot.json");
  if(p==="/api/catalog/new")return catalogFetch("new.json");
  if(p==="/api/catalog/additions")return catalogFetch("additions.json");
  if(p==="/api/catalog/creators")return catalogFetch("creators.json");
  if(p==="/api/catalog/search")return catalogSearch(q("q"));
  if(p==="/api/catalog/submit")return submitCreator(body.creator);
  /* Sources */
  if(p==="/api/sources/list")return getSources();
  if(p==="/api/sources/save"){saveSources(body);return {ok:true}}
  /* Export / Import (Phase 6) */
  if(p==="/api/export")return{tracks:library,fav:JSON.parse(localStorage.getItem("fav")||"[]"),lists:JSON.parse(localStorage.getItem("lists")||"{}"),recent:JSON.parse(localStorage.getItem("recent")||"[]"),pos:JSON.parse(localStorage.getItem("pos")||"{}"),sources:getSources()};
  if(p==="/api/import"){if(body.tracks){library=body.tracks;await store()}if(body.fav)localStorage.setItem("fav",JSON.stringify(body.fav));if(body.lists)localStorage.setItem("lists",JSON.stringify(body.lists));if(body.recent)localStorage.setItem("recent",JSON.stringify(body.recent));if(body.pos)localStorage.setItem("pos",JSON.stringify(body.pos));if(body.sources)saveSources(body.sources);return{ok:true}}
  /* Cache */
  if(p==="/api/cache/clear"){await clearCatalogCache();return {ok:true}}
  throw Error("Not found");
}
