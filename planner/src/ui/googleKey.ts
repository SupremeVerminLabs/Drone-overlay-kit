// The pilot's own Google Maps Platform key, for Google's satellite map and photorealistic 3D view. Optional: everything
// else in the planner is free with no account. The key stays in this computer's app storage and goes only to Google.
const KEY = "maps.googleKey";

export function googleKey(): string {
  try { return localStorage.getItem(KEY)?.trim() ?? ""; } catch { return ""; }
}

/** Asks for the key (Electron has no prompt()). Resolves to the saved key, or "" if none was given or it was removed. */
export function askGoogleKey(): Promise<string> {
  return new Promise((done) => {
    const d = document.createElement("dialog");
    d.className = "gkey";
    d.innerHTML = `<form method="dialog">
      <h3>Your own Google map key</h3>
      <p>Google's sharp satellite map and photorealistic 3D view (houses and trees as in Google Earth) need a Google Maps
      Platform API key from your own Google Cloud account, with billing set up and the <b>Map Tiles API</b> turned on.</p>
      <p>Google gives about 1,000 3D view openings and 100,000 satellite map tiles free each month; past that Google charges
      your account. Setting a budget alert in Google Cloud is a good idea.</p>
      <p>The key stays on this computer and goes only to Google. Google's maps are for looking: the planner's checks keep
      using USGS lidar and OpenStreetMap, and Google's terms don't allow saving its maps for offline use.</p>
      <label>API key <input name="k" autocomplete="off" spellcheck="false" size="44"></label>
      <menu><button value="save" class="primary">Save</button><button value="remove">Remove key</button><button value="cancel">Cancel</button></menu>
    </form>`;
    const input = d.querySelector("input")!;
    input.value = googleKey();
    document.body.append(d);
    d.addEventListener("close", () => {
      try {
        if (d.returnValue === "save" && input.value.trim()) localStorage.setItem(KEY, input.value.trim());
        if (d.returnValue === "remove") localStorage.removeItem(KEY);
      } catch { /* storage full or off: the key just isn't kept */ }
      d.remove();
      done(googleKey());
    });
    d.showModal();
  });
}
