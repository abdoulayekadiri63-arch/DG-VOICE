// Persistance, playlists complètes, alertes et mode hors ligne
(()=>{
const PL='dg_voice_playlists_v1';let scope=null;
const store=()=>localStorage.setItem(PL,JSON.stringify(playlists.map(p=>({name:p.name,ids:p.items.map(t=>t.id)}))));
const base=()=>scope?scope.items:tracks;
list=()=>{const L=base();if(!shuffle)return L;order=order.filter(t=>L.includes(t)).concat(L.filter(t=>!order.includes(t)));return order};
const play=playTrack;playTrack=i=>{scope=null;order=[];play(i)};
const begin=start;start=t=>{const changed=t!==playing;begin(t);save(t).catch(()=>{});if(changed)alerte('Lecture : '+t.name)};
const fav=toggleFav;toggleFav=i=>{fav(i);save(tracks[i]).catch(()=>say('Favori non enregistré.'))};
const remove=removeTracks;removeTracks=async ids=>{await remove(ids);store()};
function alerte(txt){if(!document.querySelector('#settings .switch').checked)return;const m=document.createElement('div');m.textContent=txt;m.setAttribute('role','status');m.style.cssText='position:fixed;z-index:30;left:20px;right:20px;top:16px;padding:14px;border-radius:14px;background:#14245a;color:#fff;text-align:center;pointer-events:none';document.body.append(m);setTimeout(()=>m.remove(),2500)}
renderPlaylists=()=>{const box=$id('playlistList');box.innerHTML=playlists.length?'':'<div class="empty">Créez votre première playlist.</div>';
playlists.forEach((p,i)=>{const d=document.createElement('div');d.className='playlist-card';d.style.display='block';
d.innerHTML=`<strong>♫ ${esc(p.name)}</strong><div class="muted">${p.items.length} morceau(x)</div>`;
const btn=(label,fn,where=d)=>{const b=document.createElement('button');b.className='secondary';b.textContent=label;b.style.margin='6px 6px 0 0';b.onclick=fn;where.append(b)};
btn('▶ Lire',()=>{if(!p.items.length)return say('Cette playlist est vide.');scope=p;order=[];start(p.items[0]);showScreen('player')});
btn('＋ Ajouter',()=>addToPlaylist(i));
btn('Supprimer',()=>{if(!confirm('Supprimer la playlist « '+p.name+' » ? Les morceaux restent.'))return;if(scope===p)scope=null;playlists.splice(i,1);store();renderPlaylists()});
p.items.forEach((t,n)=>{const r=document.createElement('div');r.textContent=t.name+' ';btn('Retirer',()=>{p.items.splice(n,1);store();renderPlaylists()},r);d.append(r)});
box.append(d)})};
createPlaylist=()=>{const name=(prompt('Nom de la playlist :')||'').trim();if(!name)return;playlists.push({name,items:[]});store();renderPlaylists()};
addToPlaylist=i=>{if(!tracks.length)return alert('Importez d’abord des morceaux.');const n=prompt('Numéro du morceau à ajouter :\n'+tracks.map((t,k)=>(k+1)+'. '+t.name).join('\n'));if(n===null)return;const t=tracks[Number(n)-1],p=playlists[i];if(!t)return say('Numéro invalide.');if(p.items.includes(t))return say('Déjà dans cette playlist.');p.items.push(t);store();renderPlaylists()};
const imp=importFiles.bind(null);importFiles=async f=>{const before=tracks.length;await imp(f);const k=tracks.length-before;if(k)alerte(k+' morceau(x) importé(s)')};
const note=document.querySelector('#settings .switch').closest('.setting').querySelector('small');note.textContent='Messages à l’écran : lecture et import';
(async()=>{try{const rows=await tx(s=>s.getAll());rows.sort((a,b)=>b.at-a.at);
for(const r of rows){if(tracks.some(t=>t.id===r.id))continue;const t={id:r.id,at:r.at,file:r.file,name:r.file.name.replace(/\.[^.]+$/,''),url:URL.createObjectURL(r.file),fav:!!r.fav,played:!!r.played,size:r.file.size};tracks.push(t);tags(t)}
let saved=[];try{saved=JSON.parse(localStorage.getItem(PL))||[]}catch{}
playlists=saved.map(p=>({name:p.name,items:p.ids.map(id=>tracks.find(t=>t.id===id)).filter(Boolean)}));redraw();navigator.storage?.persist?.()}catch(e){say('Impossible de relire la bibliothèque.')}})();
if('serviceWorker'in navigator&&isSecureContext&&!window.DGNative)navigator.serviceWorker.register('sw.js');
})();

// Fonctions natives Android
if(window.DGNative?.auth)(()=>{
let waiting=null;window.dgAuthDone=ok=>{const f=waiting;waiting=null;f&&f(ok)};
const ask=(title,credential)=>new Promise(r=>{if(waiting)waiting(false);waiting=r;DGNative.auth(title,credential)});
const status=()=>$id('bioStatus').textContent=localStorage.getItem(BIO_KEY)?'Empreinte activée':'Configurer l’authentification de l’appareil';
registerBiometric=async()=>{if(await ask('Activer l’empreinte',false)){localStorage.setItem(BIO_KEY,'{"native":1}');status()}else alert('Empreinte non validée. Vérifiez qu’elle est enregistrée dans les réglages du téléphone.')};
biometricUnlock=async()=>{if(!localStorage.getItem(BIO_KEY)||$id('authGate').hidden||authMode!=='unlock')return;$id('bioHint').textContent='Tapez votre code ou posez le doigt sur le capteur.';if(await ask('Déverrouiller DG VOICE',false))unlockApp();else $id('bioHint').textContent='Saisissez votre code PIN.'};
const forgot=document.createElement('button');forgot.type='button';forgot.textContent='Code oublié ?';forgot.style.cssText='display:block;margin:10px auto 0';
forgot.onclick=async()=>{if(authMode==='unlock'&&await ask('Confirmez avec le verrouillage du téléphone',true)){localStorage.removeItem('dg_voice_fails_v1');showAuth('setup')}};
$id('authForm').append(forgot);status();
const sha=async b=>[...new Uint8Array(await crypto.subtle.digest('SHA-256',b))].map(x=>x.toString(16).padStart(2,'0')).join('');
exportPicked=async()=>{const sel=tracks.filter(t=>picked.has(t.id));if(busy||!sel.length)return;busy++;const ok=[];
for(const[n,t]of sel.entries()){say(`Exportation ${n+1}/${sel.length} : ${t.name}`);try{const buf=await t.file.arrayBuffer();if(!DGNative.exportStart(t.file.name,t.file.type||'audio/mpeg'))throw 0;
for(let p=0;p<buf.byteLength;p+=393216){let s='';const part=new Uint8Array(buf,p,Math.min(393216,buf.byteLength-p));for(let i=0;i<part.length;i+=32768)s+=String.fromCharCode(...part.subarray(i,i+32768));if(!DGNative.exportChunk(btoa(s)))throw 0;await new Promise(r=>setTimeout(r))}
if(!DGNative.exportEnd(await sha(buf)))throw 0;ok.push(t.id)}catch{DGNative.exportEnd('')}}
try{await removeTracks(ok);if(ok.length)selecting=false;redraw()}finally{done(`${ok.length}/${sel.length} exporté(s) vers Musique/DG VOICE et retiré(s) de l’application.`)}};
const importer=importFiles;importFiles=async f=>{const before=new Set(tracks);await importer(f);const added=tracks.filter(t=>!before.has(t));if(!added.length)return;
let n=0;for(const t of added)if(DGNative.deleteSource(t.file.name,String(t.file.size)))n++;
say(n===added.length?n+' morceau(x) importé(s), originaux supprimés.':added.length+' importé(s). '+(added.length-n)+' original(aux) non supprimé(s) du téléphone.')};
['play','pause','ended'].forEach(e=>audio.addEventListener(e,()=>{DGNative.track(playing?.name||"");DGNative.playing(!audio.paused)}));
})();
