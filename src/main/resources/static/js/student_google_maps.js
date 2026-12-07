/**
 * TRANSITX Student Interactive Google Maps & Dynamic Destination Routing Engine
 * - Requests & watches student GPS location (blue live marker)
 * - Searchable destination input with autocomplete (any place via Google Places / Nominatim)
 * - Renders native Google Map when API key is configured, or interactive Leaflet map fallback
 * - Continuously tracks actual live driver bus GPS from Java backend (never uses static stops as bus GPS)
 * - Dynamically recalculates road route, distance, ETA & remaining travel time whenever the bus moves/reroutes
 */
(function () {
    'use strict';

    const DEFAULT_CENTER = { lat: 13.9299, lon: 75.5681 }; // Shivamogga / PESITM
    const RECALC_MIN_INTERVAL_MS = 4500;
    const RECALC_MIN_DISTANCE_KM = 0.035; // 35m movement threshold

    const state = {
        mode: 'none', // 'google' | 'leaflet'
        mapInstance: null,
        busMarker: null,
        studentMarker: null,
        studentCircle: null,
        destMarker: null,
        dynamicRouteLine: null,
        watchId: null,
        studentGps: null, // { latitude, longitude, accuracy, timestampMs }
        selectedDestination: null, // { name, latitude, longitude, subtitle }
        lastBusGps: null, // { busId, tripId, latitude, longitude, accuracy, speed, status, version, timeAgo }
        lastRouteFetchMs: 0,
        lastRoutedBusPos: null,
        searchTimer: null,
        routeRecalcInFlight: false
    };

    window.STUDENT_GPS = null;

    function haversineKm(lat1, lon1, lat2, lon2) {
        const R = 6371.0;
        const dLat = (lat2 - lat1) * Math.PI / 180;
        const dLon = (lon2 - lon1) * Math.PI / 180;
        const a = Math.sin(dLat / 2) ** 2
            + Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) * Math.sin(dLon / 2) ** 2;
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    function escapeHtmlSafe(str) {
        if (str == null) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    // ------------------------------------------------------------------
    // 1. Initialize Embedded Interactive Map (Google Maps OR Leaflet)
    // ------------------------------------------------------------------
    function initInteractiveMap() {
        const container = document.getElementById('studentInteractiveMap');
        if (!container || state.mapInstance) return;

        const hasGoogle = Boolean(window.google && window.google.maps && window.google.maps.Map);
        const engineBadge = document.getElementById('mapEngineModeBadge');

        if (hasGoogle) {
            state.mode = 'google';
            state.mapInstance = new window.google.maps.Map(container, {
                center: { lat: DEFAULT_CENTER.lat, lng: DEFAULT_CENTER.lon },
                zoom: 13,
                mapTypeControl: true,
                streetViewControl: false,
                fullscreenControl: false
            });
            state.mapInstance.addListener('click', (evt) => {
                if (!evt || !evt.latLng) return;
                const dLat = evt.latLng.lat();
                const dLon = evt.latLng.lng();
                selectCustomDestination({
                    name: `Pinned Destination (${dLat.toFixed(4)}, ${dLon.toFixed(4)})`,
                    subtitle: 'Custom pinned location on Google Map',
                    latitude: dLat,
                    longitude: dLon
                });
            });
            if (engineBadge) engineBadge.innerText = 'Google Maps Live';
        } else if (typeof L !== 'undefined') {
            state.mode = 'leaflet';
            const lMap = L.map(container, { zoomControl: true }).setView([DEFAULT_CENTER.lat, DEFAULT_CENTER.lon], 13);
            L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
                maxZoom: 19,
                attribution: '&copy; OpenStreetMap | TRANSITX Live Navigation'
            }).addTo(lMap);

            lMap.on('click', (evt) => {
                if (!evt || !evt.latlng) return;
                const dLat = evt.latlng.lat;
                const dLon = evt.latlng.lng;
                selectCustomDestination({
                    name: `Pinned Destination (${dLat.toFixed(4)}, ${dLon.toFixed(4)})`,
                    subtitle: 'Custom pinned destination on map',
                    latitude: dLat,
                    longitude: dLon
                });
            });
            state.mapInstance = lMap;
            if (engineBadge) engineBadge.innerText = 'Interactive Road Map';
        }

        // Apply any queued GPS / Bus position already collected before map mounted
        if (state.studentGps) renderStudentMarker();
        if (state.lastBusGps) renderBusMarker();
        if (state.selectedDestination) renderDestinationMarker();
    }

    // ------------------------------------------------------------------
    // 2. Student GPS Permission & Real-Time Location Tracking
    // ------------------------------------------------------------------
    function updateStudentGpsBanner(text, level) {
        const el = document.getElementById('studentGpsStatusText');
        const dot = document.getElementById('studentGpsDot');
        if (el) el.innerText = text;
        if (dot) {
            dot.style.background = level === 'ok' ? '#16a34a' : (level === 'warn' ? '#d97706' : '#dc2626');
        }
    }

    function requestStudentGpsLocation() {
        if (!('geolocation' in navigator)) {
            updateStudentGpsBanner('Geolocation not supported by this browser.', 'error');
            return;
        }
        updateStudentGpsBanner('Requesting your live GPS location...', 'warn');

        const onPos = (pos) => {
            if (!pos || !pos.coords) return;
            const lat = pos.coords.latitude;
            const lon = pos.coords.longitude;
            const acc = Math.round(pos.coords.accuracy || 25);
            if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;

            const isFirstStudentFix = !state.studentGps;
            state.studentGps = {
                latitude: lat,
                longitude: lon,
                accuracy: acc,
                timestampMs: pos.timestamp || Date.now()
            };
            window.STUDENT_GPS = state.studentGps;

            updateStudentGpsBanner(`Your GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)} (±${acc}m)`, 'ok');
            renderStudentMarker();

            // Center softly on first fix if no bus is currently visible yet
            if (isFirstStudentFix && !state.lastBusGps && state.mapInstance) {
                centerOnStudent();
            }
            if (state.selectedDestination && state.lastBusGps) {
                maybeRecalculateDynamicRoute(false);
            }
        };

        const onErr = (err) => {
            let msg = 'Unable to get your GPS location.';
            if (err && err.code === 1) {
                msg = 'Location permission denied. Enable GPS & tap Retry GPS to see yourself on map.';
            } else if (err && err.code === 2) {
                msg = 'Your device GPS signal is temporarily unavailable.';
            } else if (err && err.code === 3) {
                msg = 'GPS lookup timed out. Tap Retry GPS outdoors or with location enabled.';
            }
            updateStudentGpsBanner(msg, 'error');
        };

        navigator.geolocation.getCurrentPosition(onPos, onErr, {
            enableHighAccuracy: true,
            timeout: 10000,
            maximumAge: 10000
        });

        if (state.watchId != null) {
            navigator.geolocation.clearWatch(state.watchId);
        }
        state.watchId = navigator.geolocation.watchPosition(onPos, onErr, {
            enableHighAccuracy: true,
            timeout: 15000,
            maximumAge: 5000
        });
    }

    function renderStudentMarker() {
        if (!state.mapInstance || !state.studentGps) return;
        const { latitude: lat, longitude: lon, accuracy } = state.studentGps;

        if (state.mode === 'google') {
            const pos = { lat, lng: lon };
            if (!state.studentMarker) {
                state.studentMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title: `Your Current Location (±${accuracy}m)`,
                    icon: {
                        path: window.google.maps.SymbolPath.CIRCLE,
                        scale: 8,
                        fillColor: '#2563eb',
                        fillOpacity: 1,
                        strokeColor: '#ffffff',
                        strokeWeight: 2.5
                    },
                    zIndex: 900
                });
                state.studentCircle = new window.google.maps.Circle({
                    map: state.mapInstance,
                    center: pos,
                    radius: Math.max(10, accuracy),
                    fillColor: '#3b82f6',
                    fillOpacity: 0.14,
                    strokeColor: '#2563eb',
                    strokeOpacity: 0.4,
                    strokeWeight: 1
                });
            } else {
                state.studentMarker.setPosition(pos);
                state.studentMarker.setTitle(`Your Current Location (±${accuracy}m)`);
                if (state.studentCircle) {
                    state.studentCircle.setCenter(pos);
                    state.studentCircle.setRadius(Math.max(10, accuracy));
                }
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [lat, lon];
            if (!state.studentMarker) {
                const icon = L.divIcon({
                    className: 'student-gps-pin-wrap',
                    html: '<div style="width:16px;height:16px;border-radius:50%;background:#2563eb;border:3px solid #fff;box-shadow:0 0 0 4px rgba(37,99,235,0.28);"></div>',
                    iconSize: [20, 20],
                    iconAnchor: [10, 10]
                });
                state.studentMarker = L.marker(ll, { icon, zIndexOffset: 900 }).addTo(state.mapInstance);
                state.studentMarker.bindPopup(`<strong>Your Current Location</strong><br>GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)} (±${accuracy}m)`);
                state.studentCircle = L.circle(ll, {
                    radius: Math.max(10, accuracy),
                    color: '#2563eb',
                    fillColor: '#3b82f6',
                    fillOpacity: 0.14,
                    weight: 1
                }).addTo(state.mapInstance);
            } else {
                state.studentMarker.setLatLng(ll);
                state.studentMarker.setPopupContent(`<strong>Your Current Location</strong><br>GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)} (±${accuracy}m)`);
                if (state.studentCircle) {
                    state.studentCircle.setLatLng(ll);
                    state.studentCircle.setRadius(Math.max(10, accuracy));
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 3. Moving Live Bus Marker (Strictly Actual Driver GPS Only)
    // ------------------------------------------------------------------
    function setLiveBusLocation(busTelemetry) {
        if (!busTelemetry || busTelemetry.latitude == null || busTelemetry.longitude == null) {
            clearLiveBusMarker();
            return;
        }
        const lat = parseFloat(busTelemetry.latitude);
        const lon = parseFloat(busTelemetry.longitude);
        if (!Number.isFinite(lat) || !Number.isFinite(lon) || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
            clearLiveBusMarker();
            return;
        }

        const prev = state.lastBusGps;
        state.lastBusGps = {
            busId: busTelemetry.busId,
            tripId: busTelemetry.tripId,
            busNumber: busTelemetry.busNumber || 'College Bus',
            latitude: lat,
            longitude: lon,
            accuracy: busTelemetry.accuracy != null ? Math.round(Number(busTelemetry.accuracy)) : null,
            speed: busTelemetry.speed != null ? Number(busTelemetry.speed) : 0,
            status: busTelemetry.routeDeviationStatus || 'ON_ROUTE',
            version: busTelemetry.routeVersion || 1,
            timeAgo: busTelemetry.timeAgo || 'just now'
        };

        renderBusMarker();

        if (!prev && state.mapInstance && !state.selectedDestination) {
            centerOnBus();
        }

        // Recalculate dynamic road route to custom destination if set
        if (state.selectedDestination) {
            const movedKm = state.lastRoutedBusPos
                ? haversineKm(state.lastRoutedBusPos.lat, state.lastRoutedBusPos.lon, lat, lon)
                : 999;
            const statusChanged = prev && (prev.status !== state.lastBusGps.status || prev.version !== state.lastBusGps.version);
            if (statusChanged || movedKm >= RECALC_MIN_DISTANCE_KM) {
                maybeRecalculateDynamicRoute(Boolean(statusChanged));
            }
        }
    }

    function clearLiveBusMarker() {
        state.lastBusGps = null;
        if (state.busMarker) {
            if (state.mode === 'google') state.busMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.busMarker);
            state.busMarker = null;
        }
    }

    function renderBusMarker() {
        if (!state.mapInstance || !state.lastBusGps) return;
        const b = state.lastBusGps;
        const title = `${b.busNumber} · Live Bus GPS (${b.speed.toFixed(1)} km/h · ${b.timeAgo})`;

        if (state.mode === 'google') {
            const pos = { lat: b.latitude, lng: b.longitude };
            if (!state.busMarker) {
                state.busMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title,
                    icon: {
                        url: 'https://maps.google.com/mapfiles/ms/icons/bus.png',
                        scaledSize: new window.google.maps.Size(36, 36)
                    },
                    zIndex: 1000
                });
            } else {
                state.busMarker.setPosition(pos);
                state.busMarker.setTitle(title);
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [b.latitude, b.longitude];
            const popupHtml = `<strong>${escapeHtmlSafe(b.busNumber)}</strong><br>`
                + `Trip #${b.tripId || '--'} · ${escapeHtmlSafe(b.status)}<br>`
                + `Speed: ${b.speed.toFixed(1)} km/h · Updated ${escapeHtmlSafe(b.timeAgo)}<br>`
                + `<span class="text-muted">GPS: ${b.latitude.toFixed(5)}, ${b.longitude.toFixed(5)}</span>`;
            if (!state.busMarker) {
                const icon = L.divIcon({
                    className: 'custom-bus-div-icon',
                    html: '<div class="train-map-marker-pin" style="background:#dc2626;"><i class="fa-solid fa-bus"></i></div>',
                    iconSize: [40, 40],
                    iconAnchor: [20, 40],
                    popupAnchor: [0, -38]
                });
                state.busMarker = L.marker(ll, { icon, zIndexOffset: 1000 }).addTo(state.mapInstance);
                state.busMarker.bindPopup(popupHtml);
            } else {
                state.busMarker.setLatLng(ll);
                state.busMarker.setPopupContent(popupHtml);
            }
        }
    }

    // ------------------------------------------------------------------
    // 4. Searchable Destination Input with Autocomplete (Any Place)
    // ------------------------------------------------------------------
    function initDestinationAutocomplete() {
        const input = document.getElementById('customDestinationInput');
        const listEl = document.getElementById('destinationSuggestionsList');
        if (!input || !listEl) return;

        input.addEventListener('input', () => {
            const q = input.value.trim();
            if (state.searchTimer) clearTimeout(state.searchTimer);
            if (q.length < 2) {
                listEl.style.display = 'none';
                listEl.innerHTML = '';
                return;
            }
            state.searchTimer = setTimeout(() => fetchAutocompleteSuggestions(q), 260);
        });

        input.addEventListener('keydown', (e) => {
            if (e.key === 'Enter') {
                e.preventDefault();
                const firstBtn = listEl.querySelector('.dest-suggestion-item');
                if (firstBtn) {
                    firstBtn.click();
                } else if (input.value.trim().length >= 2) {
                    fetchAutocompleteSuggestions(input.value.trim(), true);
                }
            }
        });

        document.addEventListener('click', (e) => {
            if (!input.contains(e.target) && !listEl.contains(e.target)) {
                listEl.style.display = 'none';
            }
        });
    }

    async function fetchAutocompleteSuggestions(query, autoPickFirst = false) {
        const listEl = document.getElementById('destinationSuggestionsList');
        if (!listEl) return;
        listEl.innerHTML = '<div class="p-2 small text-muted"><i class="fa-solid fa-spinner fa-spin me-1"></i> Searching destinations...</div>';
        listEl.style.display = 'block';

        try {
            const resp = await fetch(`/api/student/places/autocomplete?q=${encodeURIComponent(query)}`);
            const data = await resp.json();
            const items = (data && data.success && Array.isArray(data.predictions)) ? data.predictions : [];

            if (items.length === 0) {
                listEl.innerHTML = '<div class="p-2 small text-muted">No matching places found. Try adding area/city name, or click directly on the map.</div>';
                return;
            }

            if (autoPickFirst) {
                pickPredictionItem(items[0]);
                return;
            }

            listEl.innerHTML = items.map((item, idx) => `
                <button type="button" class="dest-suggestion-item" data-idx="${idx}"
                        style="display:block;width:100%;text-align:left;padding:8px 12px;border:none;border-bottom:1px solid #f1f5f9;background:#fff;cursor:pointer;">
                    <div class="fw-semibold text-dark" style="font-size:0.88rem;">
                        <i class="fa-solid fa-location-dot text-danger me-1"></i> ${escapeHtmlSafe(item.name)}
                    </div>
                    <div class="text-muted" style="font-size:0.75rem;">${escapeHtmlSafe(item.subtitle || item.description || '')}</div>
                </button>
            `).join('');

            listEl.querySelectorAll('.dest-suggestion-item').forEach((btn) => {
                btn.addEventListener('click', () => {
                    const idx = parseInt(btn.getAttribute('data-idx'), 10);
                    pickPredictionItem(items[idx]);
                });
            });
        } catch (err) {
            listEl.innerHTML = '<div class="p-2 small text-danger">Destination search failed. Click directly on the map to pin destination.</div>';
        }
    }

    async function pickPredictionItem(item) {
        if (!item) return;
        const listEl = document.getElementById('destinationSuggestionsList');
        const input = document.getElementById('customDestinationInput');
        if (listEl) listEl.style.display = 'none';
        if (input) input.value = item.name || item.description || '';

        let lat = item.latitude != null ? parseFloat(item.latitude) : NaN;
        let lon = item.longitude != null ? parseFloat(item.longitude) : NaN;
        if ((!Number.isFinite(lat) || !Number.isFinite(lon)) && item.place_id) {
            try {
                const detResp = await fetch(`/api/student/places/details?place_id=${encodeURIComponent(item.place_id)}`);
                const det = await detResp.json();
                if (det && det.success) {
                    lat = parseFloat(det.latitude);
                    lon = parseFloat(det.longitude);
                }
            } catch (e) {}
        }
        if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;

        selectCustomDestination({
            name: item.name || item.description,
            subtitle: item.subtitle || '',
            latitude: lat,
            longitude: lon
        });
    }

    function selectCustomDestination(dest) {
        if (!dest || !Number.isFinite(Number(dest.latitude)) || !Number.isFinite(Number(dest.longitude))) return;
        state.selectedDestination = {
            name: dest.name || 'Selected Destination',
            subtitle: dest.subtitle || '',
            latitude: Number(dest.latitude),
            longitude: Number(dest.longitude)
        };
        const badge = document.getElementById('navDestName');
        if (badge) badge.innerText = state.selectedDestination.name;

        const clearBtn = document.getElementById('btnClearCustomDest');
        if (clearBtn) clearBtn.style.display = 'inline-block';

        renderDestinationMarker();
        maybeRecalculateDynamicRoute(true);
    }

    function clearCustomDestination() {
        state.selectedDestination = null;
        state.lastRoutedBusPos = null;
        const input = document.getElementById('customDestinationInput');
        if (input) input.value = '';
        const clearBtn = document.getElementById('btnClearCustomDest');
        if (clearBtn) clearBtn.style.display = 'none';

        if (state.destMarker) {
            if (state.mode === 'google') state.destMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.destMarker);
            state.destMarker = null;
        }
        clearDynamicRoutePolyline();
        updateDynamicMetricsUI({
            destName: 'Choose any destination above',
            distText: '--',
            etaText: '--',
            remainingText: '--',
            sourceText: '--'
        });
    }

    function renderDestinationMarker() {
        if (!state.mapInstance || !state.selectedDestination) return;
        const d = state.selectedDestination;

        if (state.mode === 'google') {
            const pos = { lat: d.latitude, lng: d.longitude };
            if (!state.destMarker) {
                state.destMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title: d.name,
                    zIndex: 950
                });
            } else {
                state.destMarker.setPosition(pos);
                state.destMarker.setTitle(d.name);
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [d.latitude, d.longitude];
            if (!state.destMarker) {
                const icon = L.divIcon({
                    className: 'custom-dest-div-icon',
                    html: '<div style="width:28px;height:28px;border-radius:50%;background:#16a34a;color:#fff;display:flex;align-items:center;justify-content:center;border:2px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,0.3);"><i class="fa-solid fa-flag-checkered" style="font-size:12px;"></i></div>',
                    iconSize: [28, 28],
                    iconAnchor: [14, 28],
                    popupAnchor: [0, -26]
                });
                state.destMarker = L.marker(ll, { icon, zIndexOffset: 950 }).addTo(state.mapInstance);
                state.destMarker.bindPopup(`<strong>Destination:</strong><br>${escapeHtmlSafe(d.name)}`);
            } else {
                state.destMarker.setLatLng(ll);
                state.destMarker.setPopupContent(`<strong>Destination:</strong><br>${escapeHtmlSafe(d.name)}`);
            }
        }
    }

    // ------------------------------------------------------------------
    // 5. Dynamic Road Routing & Live ETA Recalculation (No Fake/Static)
    // ------------------------------------------------------------------
    async function maybeRecalculateDynamicRoute(forceNow = false) {
        if (!state.selectedDestination) return;
        const busId = state.lastBusGps ? state.lastBusGps.busId : window.getCurrentSelectedBusId?.();
        if (!busId) return;

        const now = Date.now();
        if (!forceNow && state.routeRecalcInFlight) return;
        if (!forceNow && (now - state.lastRouteFetchMs) < RECALC_MIN_INTERVAL_MS) return;

        state.routeRecalcInFlight = true;
        state.lastRouteFetchMs = now;

        const d = state.selectedDestination;
        let url = `/api/student/routes/dynamic?bus_id=${encodeURIComponent(busId)}`
            + `&dest_lat=${encodeURIComponent(d.latitude)}&dest_lon=${encodeURIComponent(d.longitude)}`
            + `&dest_name=${encodeURIComponent(d.name)}`;
        if (state.studentGps) {
            url += `&student_lat=${encodeURIComponent(state.studentGps.latitude)}&student_lon=${encodeURIComponent(state.studentGps.longitude)}`;
        }

        try {
            const resp = await fetch(url);
            const data = await resp.json();
            if (!data || !data.success) return;

            if (!data.location_available || !data.bus_location) {
                clearDynamicRoutePolyline();
                updateDynamicMetricsUI({
                    destName: d.name,
                    distText: '--',
                    etaText: data.eta_text || 'Waiting for live driver GPS',
                    remainingText: 'Bus trip inactive',
                    sourceText: '--'
                });
                return;
            }

            state.lastRoutedBusPos = {
                lat: parseFloat(data.bus_location.latitude),
                lon: parseFloat(data.bus_location.longitude)
            };

            if (data.route_available && Array.isArray(data.route_geometry) && data.route_geometry.length >= 2) {
                renderDynamicRoutePolyline(data.route_geometry);
                const srcLabel = data.distance_source === 'google_routes_api' ? 'Google Routes API' : 'Live Road Routing';
                updateDynamicMetricsUI({
                    destName: d.name,
                    distText: `${Number(data.distance_km).toFixed(2)} km`,
                    etaText: data.eta_text || `${data.minutes} mins`,
                    remainingText: `${data.remaining_travel_time || data.eta_text} (${data.route_location_tag || data.bus_location.route_deviation_status || 'LIVE'})`,
                    sourceText: srcLabel
                });
                if (forceNow) fitAllNavBounds();
            } else {
                clearDynamicRoutePolyline();
                updateDynamicMetricsUI({
                    destName: d.name,
                    distText: '--',
                    etaText: 'ETA unavailable',
                    remainingText: 'Live GPS active; road path unavailable',
                    sourceText: data.distance_source || 'unavailable'
                });
            }
        } catch (err) {
            console.warn('[Student dynamic route calc notice]:', err);
        } finally {
            state.routeRecalcInFlight = false;
        }
    }

    function clearDynamicRoutePolyline() {
        if (!state.dynamicRouteLine) return;
        if (state.mode === 'google') state.dynamicRouteLine.setMap(null);
        else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.dynamicRouteLine);
        state.dynamicRouteLine = null;
    }

    function renderDynamicRoutePolyline(coordsLatLon) {
        if (!state.mapInstance || !Array.isArray(coordsLatLon) || coordsLatLon.length < 2) return;
        clearDynamicRoutePolyline();

        if (state.mode === 'google') {
            const path = coordsLatLon.map(pt => ({ lat: Number(pt[0]), lng: Number(pt[1]) }));
            state.dynamicRouteLine = new window.google.maps.Polyline({
                path,
                geodesic: true,
                strokeColor: '#1d4ed8',
                strokeOpacity: 0.9,
                strokeWeight: 5
            });
            state.dynamicRouteLine.setMap(state.mapInstance);
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const latLngs = coordsLatLon.map(pt => [Number(pt[0]), Number(pt[1])]);
            state.dynamicRouteLine = L.polyline(latLngs, {
                color: '#1d4ed8',
                weight: 5,
                opacity: 0.88,
                lineCap: 'round'
            }).addTo(state.mapInstance);
        }
    }

    function updateDynamicMetricsUI({ destName, distText, etaText, remainingText, sourceText }) {
        const elDest = document.getElementById('navDestName');
        const elDist = document.getElementById('navDistKm');
        const elEta = document.getElementById('navEtaTime');
        const elRem = document.getElementById('navRemainingTime');
        const elSrc = document.getElementById('navEngineBadge');
        if (elDest && destName != null) elDest.innerText = destName;
        if (elDist && distText != null) elDist.innerText = distText;
        if (elEta && etaText != null) elEta.innerText = etaText;
        if (elRem && remainingText != null) elRem.innerText = remainingText;
        if (elSrc && sourceText != null) elSrc.innerText = sourceText;
    }

    function centerOnBus() {
        if (!state.mapInstance || !state.lastBusGps) return;
        if (state.mode === 'google') {
            state.mapInstance.panTo({ lat: state.lastBusGps.latitude, lng: state.lastBusGps.longitude });
            if (state.mapInstance.getZoom() < 14) state.mapInstance.setZoom(14);
        } else {
            state.mapInstance.setView([state.lastBusGps.latitude, state.lastBusGps.longitude], 15);
        }
    }

    function centerOnStudent() {
        if (!state.mapInstance || !state.studentGps) {
            requestStudentGpsLocation();
            return;
        }
        if (state.mode === 'google') {
            state.mapInstance.panTo({ lat: state.studentGps.latitude, lng: state.studentGps.longitude });
            if (state.mapInstance.getZoom() < 15) state.mapInstance.setZoom(15);
        } else {
            state.mapInstance.setView([state.studentGps.latitude, state.studentGps.longitude], 15);
        }
    }

    function fitAllNavBounds() {
        if (!state.mapInstance) return;
        const pts = [];
        if (state.lastBusGps) pts.push([state.lastBusGps.latitude, state.lastBusGps.longitude]);
        if (state.studentGps) pts.push([state.studentGps.latitude, state.studentGps.longitude]);
        if (state.selectedDestination) pts.push([state.selectedDestination.latitude, state.selectedDestination.longitude]);
        if (pts.length === 0) return;

        if (state.mode === 'google') {
            const bounds = new window.google.maps.LatLngBounds();
            pts.forEach(p => bounds.extend({ lat: p[0], lng: p[1] }));
            state.mapInstance.fitBounds(bounds);
        } else if (typeof L !== 'undefined') {
            const bounds = L.latLngBounds(pts);
            state.mapInstance.fitBounds(bounds.pad(0.18));
        }
    }

    function boot() {
        initInteractiveMap();
        initDestinationAutocomplete();
        requestStudentGpsLocation();
    }

    window.StudentMapEngine = {
        boot,
        initInteractiveMap,
        requestStudentGpsLocation,
        setLiveBusLocation,
        clearLiveBusMarker,
        selectCustomDestination,
        clearCustomDestination,
        maybeRecalculateDynamicRoute,
        centerOnBus,
        centerOnStudent,
        fitAllNavBounds,
        getStudentGps: () => state.studentGps,
        getSelectedDestination: () => state.selectedDestination
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        setTimeout(boot, 0);
    }
})();
