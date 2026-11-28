const GLib = imports.gi.GLib;
const ByteArray = imports.byteArray;

const [, sourceBytes] = GLib.file_get_contents(ARGV[0]);
const html = ByteArray.toString(sourceBytes);
const inlineScript = html.match(/<script>\s*([\s\S]*?)<\/script>/);
if (!inlineScript) throw new Error('Expected the inline map script');

const created = { map: null, markers: [], poiMarkers: [], placeIcons: [], selectedPoints: 0, selectedPlaces: 0, lastPlace: null };
const map = {
  handlers: {}, layers: [], lastView: null, zoom: 12,
  fitWorld() { return this; },
  fitBounds(bounds) { this.lastFitBounds = bounds; this.fitBoundsCount = (this.fitBoundsCount || 0) + 1; return this; },
  on(name, callback) { this.handlers[name] = callback; return this; },
  addLayer(layer) { layer.added = true; this.layers.push(layer); return this; },
  removeLayer(layer) { layer.added = false; return this; },
  hasLayer(layer) { return Boolean(layer.added); },
  setView(point, zoom) { this.lastView = point; if (zoom != null) this.zoom = zoom; return this; },
  panTo(point) { this.lastView = point; return this; },
  getZoom() { return this.zoom; },
  setZoom(zoom) { this.zoom = zoom; return this; },
  invalidateSize() { return this; },
};
const layer = { addTo(target) { target.addLayer(this); return this; } };
const L = {
  map() { created.map = map; return map; },
  tileLayer() { return Object.assign({}, layer); },
  polyline() { return { ...layer, points: [], addTo(target) { target.addLayer(this); return this; }, setStyle() {}, setLatLngs(points) { this.points = points; }, getLatLngs() { return this.points; }, getBounds() { return []; } }; },
  layerGroup() { return { added: false, items: [], addTo(target) { target.addLayer(this); return this; }, addLayer(item) { this.items.push(item); return this; }, removeLayer(item) { this.items = this.items.filter(candidate => candidate !== item); return this; }, clearLayers() { this.items = []; } }; },
  divIcon(options) { created.lastIcon=options; if (options.className?.includes('place-marker')) created.placeIcons.push(options); return options; },
  marker(point, options) { return { ...layer, addTo(target) { target.addLayer(this); if (options?.icon?.className?.includes('place-marker')) created.poiMarkers.push(this); return this; }, setLatLng(next) { this.point=next; }, getElement() { return null; }, bindTooltip() { return this; }, bindPopup() { return this; }, openPopup() {}, on(name, callback) { (this.handlers ||= {})[name] = callback; return this; }, point }; },
  circleMarker(point) { const marker = { ...layer, point, addTo(target) { target.addLayer(this); created.markers.push(this); return this; }, setLatLng(next) { this.point = next; }, getLatLng() { return { lat: this.point[0], lng: this.point[1] }; } }; return marker; },
  latLngBounds(points) { return points; },
};
const document = { getElementById() { return {}; }, createElement() { return { textContent: '' }; } };
const window = { XPulseMap: {
  selectPoint() { created.selectedPoints++; },
  selectPlace(lat, lon, label) { created.selectedPlaces++; created.lastPlace = [lat, lon, label]; },
} };
class ResizeObserver { constructor(callback) { this.callback = callback; } observe() { created.resize = this.callback; } }

function assert(condition, message) { if (!condition) throw new Error(message); }
function latLng(point) { return Array.isArray(point) ? point : [point.lat, point.lng]; }
eval(inlineScript[1]);

// All four actual category keys retain distinct glyphs and selectable coordinates,
// but share the app's dark/rose marker language rather than white red-outlined boxes.
assert(/\.place-marker span\{[^}]*background:#323135/.test(html), 'POI markers need a graphite surface');
window.showPlaces([
  {point:[21.8,-105.2],category:'Gasolineras',label:'Gasolinera'},
  {point:[21.9,-105.3],category:'Restaurantes',label:'Comida'},
  {point:[22.0,-105.4],category:'Farmacias',label:'Salud'},
  {point:[22.1,-105.5],category:'Cajeros',label:'Cajero'},
]);
assert(created.placeIcons.length === 4 && new Set(created.placeIcons.map(icon => icon.html)).size === 4,
  'four category glyphs must remain distinct');
assert(created.placeIcons.every(icon => /place-(fuel|food|pharmacy|atm)/.test(icon.className)),
  'each existing category keeps its correct marker');
created.poiMarkers[3].handlers.click();
assert(created.selectedPlaces === 1 && created.lastPlace.join('|') === '22.1|-105.5|Cajero',
  'marker clicks must retain real selected coordinates and label');

// Match the native live-ride sequence: guidance mode remains read-only for
// edits while allowing current GPS position updates and the Center control.
window.setGuidanceMode(true);
window.setHistoryReadOnly(true);
const markersBeforeGuidanceFix = created.markers.length;
window.showPosition(19.4, -99.1);
assert(created.markers.length === markersBeforeGuidanceFix + 1, 'live guidance must keep/create a GPS marker');
assert(map.lastView && map.lastView[0] === 19.4 && map.lastView[1] === -99.1, 'live guidance must center on the latest GPS fix');
const viewsBeforeCenter = latLng(map.lastView);
window.startFollowing();
const viewsAfterCenter = latLng(map.lastView);
assert(viewsAfterCenter[0] === viewsBeforeCenter[0] && viewsAfterCenter[1] === viewsBeforeCenter[1], 'Center must retain a valid GPS target');
map.handlers.dblclick({ latlng: { lat: 19.5, lng: -99.2 } });
assert(created.selectedPoints === 0, 'live guidance must remain read-only for map editing');

// GPS history is read-only and must neither move the map nor create a live fix.
window.setGuidanceMode(false);
window.setHistoryReadOnly(true);
const markersBeforeHistoryFix = created.markers.length;
const viewBeforeHistoryFix = latLng(map.lastView);
window.showPosition(20.0, -100.0);
assert(created.markers.length === markersBeforeHistoryFix, 'GPS history must not create a live marker');
const viewAfterHistoryFix = latLng(map.lastView);
assert(viewAfterHistoryFix[0] === viewBeforeHistoryFix[0] && viewAfterHistoryFix[1] === viewBeforeHistoryFix[1], 'GPS history must not recenter on live GPS');
map.handlers.dblclick({ latlng: { lat: 20.1, lng: -100.1 } });
assert(created.selectedPoints === 0, 'GPS history must remain read-only for map editing');

// Planner POI bounds must not hijack the live guidance camera on resize.
window.setGuidanceMode(false);
window.setHistoryReadOnly(false);
window.showPlaces([{ point: [19.6, -99.2], category: 'Gasolineras', label: 'Gasolinera lejana' }]);
window.setGuidanceMode(true);
window.setHistoryReadOnly(true);
window.showPosition(19.41, -99.11);
const fitsBeforeGuidanceResize = map.fitBoundsCount || 0;
created.resize();
assert((map.fitBoundsCount || 0) === fitsBeforeGuidanceResize, 'guidance resize must not refit stale planner POI bounds');
assert(latLng(map.lastView)[0] === 19.41 && latLng(map.lastView)[1] === -99.11, 'guidance resize must preserve the current GPS camera target');
print('PASS: live GPS marker/recenter works; guidance clears stale POI focus; live guidance and GPS History remain map-edit read-only');

window.setGuidanceMode(false);window.setHistoryReadOnly(false);
for (const [role, symbol] of [['start','A'],['stop','1'],['finish','B']]) {
  window.showRoute([[19.41,-99.11],[19.42,-99.12]], [{lat:19.41,lon:-99.11,role,number:1,label:role}]);
  assert(created.lastIcon.html.includes('<b>'+symbol+'</b>'), 'pin must show '+symbol);
}
