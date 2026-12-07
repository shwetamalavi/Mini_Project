/**
 * TRANSITX-Real-Time bus Tracking and ETA System
 * Driver Console - Actual Phone GPS Telemetry Broadcasting Script
 */

let watchId = null;
let fallbackTimer = null;
let retryTimer = null;
let pointsSentCount = 0;
let lastSentTime = 0;
let lastSentAccuracy = null;
let hasReceivedFix = false;
const SEND_INTERVAL_MS = 3000;
let pendingGpsQueue = [];
let isFlushingQueue = false;

let mirrorPollTimer = null;
let mirrorUnsubscribe = null;

document.addEventListener('DOMContentLoaded', () => {
    if (window.FirebaseGpsSync) {
        window.FirebaseGpsSync.init().then(res => {
            if (res.ready) {
                updateFirebaseSyncIndicator('Firebase Cloud Sync Ready', true);
            } else {
                updateFirebaseSyncIndicator('Live Server Stream Active (Firebase not configured)', false);
            }
        });
    }

    // Strict Single Active Driver GPS Source:
    // - Only the device/session that started the active trip calls watchPosition() and uploads GPS.
    // - Duplicate logins on other devices enter Read-Only Mirror Mode retrieving GPS from backend.
    // - When no trip is active, telemetry stands by cleanly until Start Trip is clicked.
    if (window.ACTIVE_TRIP) {
        if (window.IS_BROADCASTER_OWNER !== false) {
            startGeolocationTracking();
        } else {
            startDriverMirrorMode(window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id);
        }
    }
});

function updateDriverAddressDisplay(lat, lon) {
    const shortEl = document.getElementById('dispDriverShortLoc');
    const fullEl = document.getElementById('dispDriverFullAddr');
    const stopEl = document.getElementById('dispDriverNearestStop');
    const cardEl = document.getElementById('driverAddressCard');
    if (!shortEl || !fullEl) return;

    const resolver = window.LocationLabelResolver;
    const locKey = resolver ? resolver.makeKey(lat, lon) : `${lat.toFixed(4)},${lon.toFixed(4)}`;
    if (cardEl && cardEl.dataset.locKey === locKey && cardEl.dataset.resolved === 'true') {
        return;
    }
    if (cardEl) {
        cardEl.dataset.locKey = locKey || '';
        cardEl.dataset.resolved = 'false';
    }

    const applyGeo = (geo) => {
        if (!geo) return;
        shortEl.innerText = geo.short_name || `${lat.toFixed(5)}, ${lon.toFixed(5)}`;
        fullEl.innerText = geo.full_address || `${lat.toFixed(6)}, ${lon.toFixed(6)}`;
        if (stopEl) {
            if (geo.nearest_stop_label) {
                stopEl.style.display = 'block';
                stopEl.innerHTML = `<i class="fa-solid fa-signs-post me-1"></i>${resolver ? resolver.escapeHtml(geo.nearest_stop_label) : geo.nearest_stop_label}`;
            } else {
                stopEl.style.display = 'none';
            }
        }
        if (cardEl) cardEl.dataset.resolved = 'true';
    };

    const cached = resolver ? resolver.getCached(lat, lon) : null;
    if (cached) {
        applyGeo(cached);
        return;
    }

    shortEl.innerText = 'Resolving street & area...';
    fullEl.innerText = `Coordinates: ${lat.toFixed(5)}, ${lon.toFixed(5)}`;
    if (resolver && locKey) {
        resolver.resolve(lat, lon).then((geo) => {
            if (!geo || (cardEl && cardEl.dataset.locKey !== locKey)) return;
            applyGeo(geo);
        });
    }
}

function startDriverMirrorMode(busId) {
    stopGeolocationTracking();
    const badge = document.getElementById('gpsConnectionStatus');
    const logEl = document.getElementById('gpsStatusMessage');
    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-warning';
        badge.innerText = 'Mirror Mode (Read-Only)';
    }
    if (logEl) {
        logEl.removeAttribute('data-i18n');
        logEl.innerText = 'Another device is the authorized GPS broadcaster. Retrieving live bus GPS from server...';
    }
    if (!busId) return;

    const applyMirrorLoc = (loc) => {
        if (!loc || loc.latitude == null || loc.longitude == null) return;
        const lat = parseFloat(loc.latitude);
        const lon = parseFloat(loc.longitude);
        const acc = loc.accuracy != null && !isNaN(parseFloat(loc.accuracy)) ? Math.round(parseFloat(loc.accuracy)) : null;
        const spd = loc.speed != null && !isNaN(parseFloat(loc.speed)) ? parseFloat(loc.speed).toFixed(1) : '0.0';
        const tAgo = loc.time_ago || loc.timeAgo || new Date().toLocaleTimeString();

        const latEl = document.getElementById('dispGpsLat');
        const lonEl = document.getElementById('dispGpsLon');
        const spdEl = document.getElementById('dispGpsSpeed');
        const accEl = document.getElementById('dispGpsAccuracy');
        const lastEl = document.getElementById('dispGpsLastUpdated');
        if (latEl) latEl.innerText = lat.toFixed(6);
        if (lonEl) lonEl.innerText = lon.toFixed(6);
        if (spdEl) spdEl.innerHTML = `${spd} <small>km/h</small>`;
        if (accEl) accEl.innerHTML = acc != null ? `&plusmn; ${acc} <small>m (Mirrored)</small>` : '&plusmn; -- <small>m</small>';
        if (lastEl) lastEl.innerText = `Server Sync: ${tAgo}`;
        updateDriverAddressDisplay(lat, lon);
        if (logEl) {
            const cached = window.LocationLabelResolver ? window.LocationLabelResolver.getCached(lat, lon) : null;
            const placeTag = (cached && cached.short_name) ? `${cached.short_name} — ` : '';
            logEl.innerText = `[Mirror Read-Only] ${placeTag}GPS: ${lat.toFixed(6)}, ${lon.toFixed(6)} (±${acc ?? '--'}m, ${spd} km/h)`;
        }
    };

    if (window.FirebaseGpsSync && !mirrorUnsubscribe) {
        window.FirebaseGpsSync.subscribeBus(busId, (locData) => {
            if (locData && locData.trip_ended) {
                window.location.reload();
                return;
            }
            applyMirrorLoc(locData);
        }).then(unsub => { mirrorUnsubscribe = unsub; });
    }

    const fetchMirror = async () => {
        try {
            const resp = await fetch(`/api/buses/${busId}/location`);
            const data = await resp.json();
            if (data && data.location_available && (data.location || data.bus_location)) {
                applyMirrorLoc(data.location || data.bus_location);
            } else if (data && data.bus && !data.bus.is_active_trip) {
                window.location.reload();
            }
        } catch (e) {}
    };
    fetchMirror();
    if (!mirrorPollTimer) mirrorPollTimer = setInterval(fetchMirror, 4000);
}

function updateFirebaseSyncIndicator(text, ok) {
    const el = document.getElementById('firebaseSyncStatus');
    if (!el) return;
    if (ok) {
        el.className = 'small mt-2 text-success font-semibold';
        el.innerHTML = `<i class="fa-solid fa-cloud-arrow-up"></i> ${text}`;
    } else {
        el.className = 'small mt-2 text-info font-semibold';
        el.innerHTML = `<i class="fa-solid fa-tower-broadcast"></i> ${text}`;
    }
}

async function handleStartTrip(event) {
    event.preventDefault();

    const busId = document.getElementById('selectBus').value;
    const routeId = document.getElementById('selectRoute').value;
    const notes = document.getElementById('tripNotes').value.trim();

    if (!busId || !routeId) {
        alert(typeof t === 'function' ? t('alert_select_bus_route') : 'Please select both a bus fleet and a route.');
        return;
    }

    const btnStart = document.getElementById('btnStartTrip');
    btnStart.disabled = true;
    btnStart.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> ' + (typeof t === 'function' ? t('btn_initializing_trip') : 'Initializing Trip & GPS...');

    if ('geolocation' in navigator) {
        try {
            navigator.geolocation.getCurrentPosition(() => {}, () => {}, { enableHighAccuracy: true, timeout: 2500, maximumAge: 10000 });
        } catch (e) {}
    }

    try {
        const response = await fetch('/driver/start-trip', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                bus_id: parseInt(busId),
                route_id: parseInt(routeId),
                notes: notes
            })
        });

        const data = await response.json();

        if (data.success || data.conflict) {
            if (data.conflict) alert(data.error);
            window.location.reload();
        } else {
            alert('Error: ' + (data.error || 'Could not start trip.'));
            btnStart.disabled = false;
            btnStart.innerHTML = '<i class="fa-solid fa-play"></i> ' + (typeof t === 'function' ? t('btn_start_trip') : 'Start Trip & Begin GPS Broadcasting');
        }
    } catch (err) {
        console.error('[Start Trip Error]:', err);
        alert(typeof t === 'function' ? t('alert_network_error') : 'Network error communicating with server.');
        btnStart.disabled = false;
        btnStart.innerHTML = '<i class="fa-solid fa-play"></i> ' + (typeof t === 'function' ? t('btn_start_trip') : 'Start Trip & Begin GPS Broadcasting');
    }
}

async function handleStopTrip(tripId) {
    const confirmPrompt = typeof t === 'function' ? t('confirm_stop_trip') : 'Are you sure you want to stop this trip? This will end GPS broadcasting for this journey.';
    if (!confirm(confirmPrompt)) {
        return;
    }

    stopGeolocationTracking();

    try {
        const response = await fetch('/driver/stop-trip', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ trip_id: tripId })
        });

        const data = await response.json();

        const activeBusId = window.ACTIVE_TRIP ? (window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id) : null;
        if (data.success) {
            if (activeBusId && window.FirebaseGpsSync && typeof window.FirebaseGpsSync.clearBusLocation === 'function') {
                await window.FirebaseGpsSync.clearBusLocation(activeBusId);
            }
            alert(data.message);
            window.location.reload();
        } else {
            alert('Error: ' + (data.error || 'Failed to stop trip.'));
        }
    } catch (err) {
        console.error('[Stop Trip Error]:', err);
        alert(typeof t === 'function' ? t('alert_stop_failure') : 'Network failure while stopping trip.');
    }
}

function clearGpsTimers() {
    if (fallbackTimer) { clearTimeout(fallbackTimer); fallbackTimer = null; }
    if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
}

/**
 * Start Continuous High-Accuracy Device GPS Tracking + Fast Coarse Fallback
 */
function startGeolocationTracking() {
    if (!('geolocation' in navigator)) {
        displayGpsError(typeof t === 'function' ? t('gps_not_supported') : 'Geolocation API is not supported by your browser or smartphone.');
        return;
    }
    if (!window.isSecureContext && window.location.hostname !== 'localhost' && window.location.hostname !== '127.0.0.1') {
        displayGpsError('Browser blocked GPS because this page is not loaded over HTTPS. Open the HTTPS tunnel URL on your phone.');
        return;
    }

    stopGeolocationTracking();
    hasReceivedFix = false;

    const badge = document.getElementById('gpsConnectionStatus');
    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-primary';
        badge.innerText = typeof t === 'function' ? t('disp_status_acquiring') : 'Acquiring GPS Fix...';
    }

    const highAccuracyOpts = {
        enableHighAccuracy: true,
        maximumAge: 0,
        timeout: 20000
    };

    watchId = navigator.geolocation.watchPosition(
        (pos) => onLocationSuccess(pos, false),
        onLocationError,
        highAccuracyOpts
    );

    // If high-accuracy GPS hasn't locked within 3.5s (common indoors), fetch a fast network/Wi-Fi fix immediately
    // while keeping high-accuracy watchPosition running to refine coordinates to satellite precision.
    fallbackTimer = setTimeout(() => {
        if (!hasReceivedFix) {
            navigator.geolocation.getCurrentPosition(
                (pos) => onLocationSuccess(pos, true),
                () => {},
                { enableHighAccuracy: false, maximumAge: 5000, timeout: 10000 }
            );
        }
    }, 3500);
}

function stopGeolocationTracking() {
    clearGpsTimers();
    if (watchId !== null) {
        navigator.geolocation.clearWatch(watchId);
        watchId = null;
    }
}

function onLocationSuccess(position, forceSend = false) {
    if (!position || !position.coords) return;
    const lat = position.coords.latitude;
    const lon = position.coords.longitude;
    if (lat == null || lon == null || isNaN(lat) || isNaN(lon)) return;
    if (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001) {
        displayGpsError('Rejected invalid (0, 0) GPS coordinate fix. Waiting for valid satellite/network fix...');
        return;
    }

    const fixTimestampMs = (typeof position.timestamp === 'number' && position.timestamp > 0)
        ? position.timestamp
        : Date.now();
    const fixAgeMs = Date.now() - fixTimestampMs;
    if (fixAgeMs > 120000) {
        const ageSec = Math.round(fixAgeMs / 1000);
        displayGpsError(`Rejected stale cached GPS fix (${ageSec}s old). Requesting fresh location from device...`, true);
        if ('geolocation' in navigator) {
            navigator.geolocation.getCurrentPosition(
                (freshPos) => onLocationSuccess(freshPos, true),
                () => {},
                { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 }
            );
        }
        return;
    }

    hasReceivedFix = true;
    clearGpsTimers();

    const accuracy = position.coords.accuracy != null ? Math.round(position.coords.accuracy) : null;
    const rawSpeed = position.coords.speed;
    const speedKmh = (rawSpeed !== null && !isNaN(rawSpeed) && rawSpeed > 0) ? (rawSpeed * 3.6).toFixed(1) : '0.0';
    const heading = (position.coords.heading != null && !isNaN(position.coords.heading)) ? position.coords.heading : 0.0;
    const fixTimeStr = new Date(fixTimestampMs).toLocaleTimeString();

    // Update UI coordinates cleanly on driver device
    const latEl = document.getElementById('dispGpsLat');
    const lonEl = document.getElementById('dispGpsLon');
    const spdEl = document.getElementById('dispGpsSpeed');
    const accEl = document.getElementById('dispGpsAccuracy');
    const lastUpdEl = document.getElementById('dispGpsLastUpdated');
    if (latEl) latEl.innerText = lat.toFixed(6);
    if (lonEl) lonEl.innerText = lon.toFixed(6);
    if (spdEl) spdEl.innerHTML = `${speedKmh} <small>km/h</small>`;
    if (lastUpdEl && !window.ACTIVE_TRIP) lastUpdEl.innerText = `Device Fix: ${fixTimeStr}`;
    updateDriverAddressDisplay(lat, lon);
    if (accEl) {
        if (accuracy != null) {
            const qualityTag = accuracy <= 30 ? 'High GPS' : (accuracy <= 150 ? 'Moderate' : 'Coarse/Indoor');
            accEl.innerHTML = `&plusmn; ${accuracy} <small>m (${qualityTag})</small>`;
        } else {
            accEl.innerHTML = `&plusmn; -- <small>m</small>`;
        }
    }

    if (accuracy != null && accuracy > 150) {
        displayGpsError(`Poor GPS accuracy (±${accuracy}m) — signal weak indoors. Keep device near window/outdoors for precise tracking.`, true);
    } else {
        const errBox = document.getElementById('driverGpsError');
        if (errBox) errBox.style.display = 'none';
    }

    const badge = document.getElementById('gpsConnectionStatus');
    const log = document.getElementById('gpsStatusMessage');
    if (!window.ACTIVE_TRIP) {
        if (badge) {
            badge.removeAttribute('data-i18n');
            badge.className = 'badge badge-info';
            badge.innerText = 'GPS Locked (Standby)';
        }
        if (log) {
            log.removeAttribute('data-i18n');
            log.innerText = `Device GPS ready (${lat.toFixed(6)}, ${lon.toFixed(6)}, ±${accuracy ?? '--'}m). Click Start Trip to broadcast live.`;
        }
        return;
    }

    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = (accuracy != null && accuracy > 150) ? 'badge badge-warning pulse-badge' : 'badge badge-success pulse-badge';
        badge.innerText = (accuracy != null && accuracy > 150)
            ? 'Signal Weak (GPS)'
            : (typeof t === 'function' ? t('disp_status_transmitting') : 'Transmitting GPS');
    }

    // Send immediately on first fix or if accuracy improved markedly (>20m better), otherwise throttle every 3s
    const now = Date.now();
    const accuracyImproved = (accuracy != null && lastSentAccuracy != null && (lastSentAccuracy - accuracy) >= 20);
    if (forceSend || lastSentTime === 0 || accuracyImproved || (now - lastSentTime >= SEND_INTERVAL_MS)) {
        lastSentTime = now;
        lastSentAccuracy = accuracy;
        sendLocationToBackend(lat, lon, accuracy, parseFloat(speedKmh), heading, fixTimestampMs);
    }
}

function onLocationError(error) {
    let errorMsg = '';
    let shouldAutoRetry = false;

    switch (error.code) {
        case error.PERMISSION_DENIED:
            errorMsg = typeof t === 'function' ? t('gps_permission_denied') : 'Location permission was denied. Please allow location access in browser/phone settings.';
            break;
        case error.POSITION_UNAVAILABLE:
            errorMsg = typeof t === 'function' ? t('gps_position_unavailable') : 'GPS signal unavailable. Turn ON Location/GPS and try retrying.';
            shouldAutoRetry = true;
            break;
        case error.TIMEOUT:
            errorMsg = typeof t === 'function' ? t('gps_timeout') : 'High-accuracy GPS timed out — trying network/coarse fix and retrying...';
            shouldAutoRetry = true;
            break;
        default:
            errorMsg = typeof t === 'function' ? t('gps_unknown_error') : 'An unknown GPS error occurred (' + error.message + ').';
            shouldAutoRetry = true;
            break;
    }

    if (shouldAutoRetry) {
        // Attempt quick coarse fix right away while scheduling watcher retry
        navigator.geolocation.getCurrentPosition(
            (pos) => onLocationSuccess(pos, true),
            () => displayGpsError(errorMsg),
            { enableHighAccuracy: false, maximumAge: 5000, timeout: 8000 }
        );
        clearTimeout(retryTimer);
        retryTimer = setTimeout(() => {
            if (!hasReceivedFix) startGeolocationTracking();
        }, 4000);
    } else {
        displayGpsError(errorMsg);
    }
}

function displayGpsError(message, isWarningOnly = false) {
    const errorBox = document.getElementById('driverGpsError');
    const errorText = document.getElementById('driverGpsErrorText');
    const badge = document.getElementById('gpsConnectionStatus');
    const log = document.getElementById('gpsStatusMessage');

    if (errorBox) {
        errorBox.style.display = 'flex';
        errorBox.style.background = isWarningOnly ? '#fffbeb' : '';
        errorBox.style.borderColor = isWarningOnly ? '#f59e0b' : '';
        errorBox.style.color = isWarningOnly ? '#92400e' : '';
    }
    if (errorText) errorText.innerText = message;
    if (!isWarningOnly && badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-danger';
        badge.innerText = typeof t === 'function' ? t('disp_status_denied') : 'GPS Inactive / Denied';
    }
    if (log) {
        log.removeAttribute('data-i18n');
        log.innerText = isWarningOnly ? `[GPS Warning]: ${message}` : `[GPS Error]: ${message}`;
    }
}

async function sendLocationToBackend(lat, lon, accuracy, speed, heading, clientTimestampMs = Date.now()) {
    if (!window.ACTIVE_TRIP) return;

    const tripId = window.ACTIVE_TRIP.id || window.ACTIVE_TRIP.tripId;
    const busId = window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id;

    if (!tripId || !busId) {
        displayGpsError('Missing active trip or assigned bus ID.');
        return;
    }

    const payload = {
        trip_id: tripId,
        bus_id: busId,
        driver_id: window.ACTIVE_TRIP.driverId || window.ACTIVE_TRIP.driver_id || null,
        driver_name: window.ACTIVE_TRIP.driverName || window.ACTIVE_TRIP.driver_name || null,
        route_id: window.ACTIVE_TRIP.routeId || window.ACTIVE_TRIP.route_id || null,
        route_name: window.ACTIVE_TRIP.routeName || window.ACTIVE_TRIP.route_name || null,
        latitude: lat,
        longitude: lon,
        accuracy: accuracy,
        speed: speed,
        heading: heading,
        client_timestamp_ms: clientTimestampMs,
        timestamp: new Date().toISOString()
    };

    try {
        const response = await fetch('/driver/update-location', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });

        const data = await response.json();

        if (response.ok && data.success) {
            pointsSentCount++;
            const errBox = document.getElementById('driverGpsError');
            if (errBox && errBox.dataset.networkError === 'true') {
                errBox.style.display = 'none';
                errBox.dataset.networkError = 'false';
            }
            const suffix = typeof t === 'function' ? t('points_sent_suffix') : 'Points Sent';
            const cntEl = document.getElementById('dispPointsCount');
            if (cntEl) cntEl.innerText = `${pointsSentCount} ${suffix}`;
            const now = new Date().toLocaleTimeString();
            const lastUpdEl = document.getElementById('dispGpsLastUpdated');
            if (lastUpdEl) lastUpdEl.innerText = `Last Update: ${now}`;
            const logEl = document.getElementById('gpsStatusMessage');
            if (logEl) {
                logEl.removeAttribute('data-i18n');
                const cached = window.LocationLabelResolver ? window.LocationLabelResolver.getCached(lat, lon) : null;
                const placeTag = (cached && cached.short_name) ? `${cached.short_name} — ` : '';
                const routeTag = (data.route_deviation_status && data.route_deviation_status !== 'ON_ROUTE')
                    ? ` [${data.route_deviation_status} v${data.route_version || 1}]`
                    : '';
                logEl.innerText = `[${now}] Actual GPS Sent: ${placeTag}${lat.toFixed(6)}, ${lon.toFixed(6)} (±${accuracy ?? '--'}m, ${speed} km/h)${routeTag}`;
            }
            if (pendingGpsQueue.length > 0 && !isFlushingQueue) {
                flushPendingGpsQueue();
            }
        } else if (response.status === 409 && data && data.trip_ended) {
            pendingGpsQueue = [];
            window.ACTIVE_TRIP = null;
            const badge = document.getElementById('gpsConnectionStatus');
            if (badge) {
                badge.removeAttribute('data-i18n');
                badge.className = 'badge badge-secondary';
                badge.innerText = 'Trip Ended';
            }
            const logEl = document.getElementById('gpsStatusMessage');
            if (logEl) {
                logEl.removeAttribute('data-i18n');
                logEl.innerText = data.error || 'Trip has ended. GPS broadcasting stopped.';
            }
            displayGpsError(data.error || 'This trip has ended. GPS broadcasting stopped.', true);
            return;
        } else {
            if (response.status === 401 || response.status === 403) {
                pendingGpsQueue = [];
                window.ACTIVE_TRIP = null;
            }
            displayGpsError(data.error || 'Server rejected telemetry update.');
            return;
        }
    } catch (err) {
        console.error('[Network broadcast error]:', err);
        if (pendingGpsQueue.length >= 5) pendingGpsQueue.shift();
        pendingGpsQueue.push(payload);
        const errBox = document.getElementById('driverGpsError');
        if (errBox) errBox.dataset.networkError = 'true';
        displayGpsError('Internet connection interrupted — buffering GPS fixes and retrying automatically when back online.', true);
    }

    if (window.FirebaseGpsSync && window.ACTIVE_TRIP) {
        const fbRes = await window.FirebaseGpsSync.publishDriverLocation(busId, payload);
        if (fbRes.ok) {
            updateFirebaseSyncIndicator(`Firebase Synced (${new Date().toLocaleTimeString()})`, true);
        } else if (!fbRes.unconfigured) {
            updateFirebaseSyncIndicator(`Firebase Sync Error: ${fbRes.error}`, false);
        }
    }
}

async function flushPendingGpsQueue() {
    if (isFlushingQueue || pendingGpsQueue.length === 0 || !window.ACTIVE_TRIP) return;
    isFlushingQueue = true;
    try {
        while (pendingGpsQueue.length > 0 && window.ACTIVE_TRIP) {
            const nextFix = pendingGpsQueue[0];
            const resp = await fetch('/driver/update-location', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(nextFix)
            });
            if (!resp.ok) break;
            pendingGpsQueue.shift();
            pointsSentCount++;
        }
    } catch (e) {
        // Retry on next fix when connection restores
    } finally {
        isFlushingQueue = false;
    }
}

function toggleSimulation() {
    if (window.ACTIVE_TRIP && window.IS_BROADCASTER_OWNER === false) {
        displayGpsError('Mirror Mode: Another device owns active GPS broadcasting for this trip.', true);
        return;
    }
    if (!('geolocation' in navigator)) {
        displayGpsError('Geolocation is not supported on this device.');
        return;
    }
    if (!window.ACTIVE_TRIP) {
        const log = document.getElementById('gpsStatusMessage');
        if (log) {
            log.removeAttribute('data-i18n');
            log.innerText = 'Click Start Trip first to acquire GPS and begin live broadcasting.';
        }
        return;
    }
    const log = document.getElementById('gpsStatusMessage');
    if (log) log.innerText = 'Requesting fresh high-accuracy GPS fix from device hardware...';
    startGeolocationTracking();
}
