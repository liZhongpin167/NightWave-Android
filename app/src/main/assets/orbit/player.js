"use strict";
// One SDK instance per document. The host gets only event categories and the
// in-memory device ID; the SDK gets a fresh access token on demand.
function orbitPlayer(report, credentials, deviceName) {
  let player, closed=false;
  function send(kind, id) {
    if (!closed) report(kind, id || "");
  }
  function publish(state, event) {
    if (!state) return send("idle");
    const track=state.track_window && state.track_window.current_track;
    if (!track || !track.uri) return;
    // Use only URLs accepted by the native WebProbe, preferring the largest square crop.
    let image, bestSide=-1;
    const images=track.album && track.album.images;
    if (Array.isArray(images)) for (const item of images) {
      if (!item || typeof item.url!=="string" || !/^https:\/\/i\.scdn\.co\/\S+$/.test(item.url)) continue;
      const w=Number(item.width), h=Number(item.height);
      const side=Number.isSafeInteger(w) && Number.isSafeInteger(h) ? Math.max(0,Math.min(w,h)) : 0;
      if (side>bestSide) { image=item; bestSide=side; }
    }
    send(event, JSON.stringify({
      context:state.context && state.context.uri, albumUri:track.album && track.album.uri,
      uri:track.uri, title:track.name, album:track.album && track.album.name, artist:(track.artists||[]).map(a=>a.name).join(" / "),
      original:track.linked_from && track.linked_from.uri, image:image && image.url,
      duration:Math.floor(state.duration), position:Math.floor(state.position),
      paused:state.paused, loading:!!state.loading, shuffle:!!state.shuffle, repeat:state.repeat_mode
    }));
  }
  async function control(action) {
    if (!player || closed) return;
    if (action.startsWith("rename:")) {
      const split=action.indexOf(":",7);
      if (split<0) return;
      const seq=action.slice(7,split), name=action.slice(split+1);
      try { await player.setName(name); send("renamed",seq+":"+name); }
      catch (_) { send("rename_error",seq); }
      return;
    }
    try {
      switch(action) {
        case "sample": break;
        case "pause": await player.pause();break;
        case "play": await player.resume();break;
        case "next": await player.nextTrack();break;
        case "previous": await player.previousTrack();break;
        default:
          if (!/^seek:[0-9]{1,9}$/.test(action)) return;
          await player.seek(Number(action.slice(5)));
      }
      if(!closed)publish(await player.getCurrentState(),"sample");
    } catch (_) {send("control_error");}
  }
  function connect() {
    if (closed || player) return;
    try {
      player = new Spotify.Player({
        name: deviceName || "NightWave",
        getOAuthToken(cb) {
          credentials().then(value => {
            if (!closed && value) cb(value);
          }).catch(() => send("renew_error"));
        }
      });
      for (const event of ["initialization_error", "authentication_error", "account_error", "playback_error"]) {
        player.addListener(event, () => send(event));
      }
      player.addListener("ready", e => {
        if (!e || typeof e.device_id !== "string" || !e.device_id.trim()) return send("empty_id");
        send("ready", e.device_id);
      });
      player.addListener("not_ready", e => send("not_ready", e && e.device_id));
      player.addListener("player_state_changed", state=>publish(state,"changed"));
      player.addListener("autoplay_failed", ()=>send("autoplay_failed"));
      send("connecting");
      player.connect().then(ok => {
        if (!ok) send("connect_failed");
      }).catch(() => send("connect_failed"));
    } catch (_) { send("initialization_error"); }
  }
  window.onSpotifyWebPlaybackSDKReady = connect;
  if (window.Spotify && window.Spotify.Player) connect();
  else {
    function load(attempt) {
      if (closed || player) return;
      const script = document.createElement("script");
      script.src = "https://sdk.scdn.co/spotify-player.js";
      script.onerror = () => {
        script.remove();
        if (closed || player) return;
        if (attempt < 2) setTimeout(() => load(attempt + 1), attempt ? 3500 : 1200);
        else send("script_error");
      };
      document.head.appendChild(script);
    }
    load(0);
  }
  function close() {
    if (closed) return;
    closed=true;
    if (player) player.disconnect();
  }
  window.addEventListener("pagehide",close,{once:true});
  close.control=control;
  return close;
}
