/**
 * TRANSITX-Real-Time bus Tracking and ETA System
 * Driver Console - GPS Telemetry Broadcasting Script
 *
 * Responsibilities:
 * 1. Capture real-time device coordinates via HTML5 navigator.geolocation API.
 * 2. Continuously stream latitude, longitude, speed, heading to the Flask backend.
 * 3. Manage trip lifecycle: Dynamic bus selection, Start Trip, Stop Trip.
 * 4. Handle GPS errors: Permission Denied, GPS Off, Signal Loss, Network Failures.
 * 5. Provide Presentation Simulation Mode for indoor testing and college viva demos.
 */

let watchId = null;
let pointsSentCount = 0;
let lastSentTime = 0;
const SEND_INTERVAL_MS = 3000; // Throttle sending to backend every 3 seconds

// Simulation state (for testing / college presentations)
let simInterval = null;
let simIndex = 0;

// Realistic Shivamogga Transit Coordinates for presentation simulations
const ROUTE_SIMULATIONS = {
    1: [
        { lat: 13.92899000, lon: 75.56806000, speed: 20.0 }, // Shivamogga KSRTC Bus Stand
        { lat: 13.93500000, lon: 75.57150000, speed: 25.0 }, // Gopi Circle / Nehru Road
        { lat: 13.93280000, lon: 75.56300000, speed: 30.0 }, // Mahaveer Circle / Durgigudi
        { lat: 13.94740000, lon: 75.54330000, speed: 35.0 }, // Alkola Circle (Sagar Road)
        { lat: 13.95110000, lon: 75.53500000, speed: 38.0 }, // Navule Bypass Junction
        { lat: 13.95750000, lon: 75.51950000, speed: 32.0 }, // Kotegangoor Post
        { lat: 13.96150000, lon: 75.50820000, speed: 15.0 }  // PESITM Campus Gate, Sagar Road
    ],
    2: [
        { lat: 13.94380000, lon: 75.58360000, speed: 25.0 }, // Shivamogga Town Railway Station
        { lat: 13.94920000, lon: 75.55920000, speed: 30.0 }, // Vinobhanagar Main Road
        { lat: 13.94091000, lon: 75.54996000, speed: 35.0 }, // APMC Market Yard
        { lat: 13.94740000, lon: 75.54330000, speed: 32.0 }, // Alkola Circle
        { lat: 13.95110000, lon: 75.53500000, speed: 35.0 }, // Navule Gate
        { lat: 13.96150000, lon: 75.50820000, speed: 15.0 }  // PESITM Campus Gate
    ],
    3: [
        { lat: 13.91200000, lon: 75.57800000, speed: 22.0 }, // Vidyanagar B.H. Road
        { lat: 13.92899000, lon: 75.56806000, speed: 28.0 }, // Shivamogga KSRTC Central Stand
        { lat: 13.93500000, lon: 75.57150000, speed: 30.0 }, // Gopi Circle
        { lat: 13.94740000, lon: 75.54330000, speed: 35.0 }, // Alkola Circle
        { lat: 13.95750000, lon: 75.51950000, speed: 32.0 }, // Kotegangoor Post
        { lat: 13.96150000, lon: 75.50820000, speed: 15.0 }  // PESITM Campus Gate
    ],
    4: [
        { lat: 14.04736710, lon: 75.45545960, speed: 25.0 }, // Arenakoppa (Exact Google Maps location)
        { lat: 14.03100000, lon: 75.45380000, speed: 45.0 }, // Towards Ayanur (NH-206)
        { lat: 14.01520000, lon: 75.45230000, speed: 30.0 }, // Ayanur Bus Stand
        { lat: 14.00350000, lon: 75.46500000, speed: 50.0 }, // Sagar Road NH-206
        { lat: 13.99180000, lon: 75.47820000, speed: 40.0 }, // Haramaghatta Cross
        { lat: 13.98190000, lon: 75.48810000, speed: 45.0 }, // Kumsi-Sagar Highway
        { lat: 13.97200000, lon: 75.49800000, speed: 35.0 }, // Navule Bypass Junction
        { lat: 13.96600000, lon: 75.50300000, speed: 30.0 }, // Approaching Campus
        { lat: 13.96150000, lon: 75.50820000, speed: 15.0 }  // PESITM Campus Gate
    ],
    5: [
        { lat: 13.85268500, lon: 75.71487280, speed: 25.0 }, // Bhadravathi (Hutha Colony / B.H. Road Origin)
        { lat: 13.84350000, lon: 75.70320000, speed: 30.0 }, // Bhadravathi KSRTC Bus Stand Circle
        { lat: 13.86400000, lon: 75.67000000, speed: 50.0 }, // NH-69 B.H. Highway Stretch
        { lat: 13.88200000, lon: 75.64200000, speed: 55.0 }, // Nidige Industrial Area Cross
        { lat: 13.89900000, lon: 75.61000000, speed: 50.0 }, // Machchehalli Highway Stretch
        { lat: 13.91200000, lon: 75.57800000, speed: 35.0 }, // Vidyanagar Junction (B.H. Road)
        { lat: 13.93500000, lon: 75.57150000, speed: 30.0 }, // Gopi Circle / Central Stand
        { lat: 13.94740000, lon: 75.54330000, speed: 35.0 }, // Alkola Circle (Sagar Road)
        { lat: 13.95110000, lon: 75.53500000, speed: 38.0 }, // Navule Bypass Junction
        { lat: 13.95750000, lon: 75.51950000, speed: 35.0 }, // Kotegangoor Post
        { lat: 13.96150000, lon: 75.50820000, speed: 15.0 }  // PESITM Campus Gate, Sagar Road
    ]
};

const SIMULATION_COORDINATES = ROUTE_SIMULATIONS[1];

function getActiveSimulationCoordinates() {
    if (window.ACTIVE_TRIP) {
        const rId = window.ACTIVE_TRIP.routeId || window.ACTIVE_TRIP.route_id;
        if (rId && ROUTE_SIMULATIONS[rId]) {
            return ROUTE_SIMULATIONS[rId];
        }
    }
    return ROUTE_SIMULATIONS[4] || ROUTE_SIMULATIONS[1];
}

document.addEventListener('DOMContentLoaded', () => {
    // If an active trip is ongoing, begin GPS tracking immediately
    if (window.ACTIVE_TRIP) {
        startGeolocationTracking();
    }
});

/**
 * Handle Trip Start Submission
 */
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

        if (data.success) {
            // Reload page to enter Active Trip state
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

/**
 * Handle Trip Stop Action
 */
async function handleStopTrip(tripId) {
    const confirmPrompt = typeof t === 'function' ? t('confirm_stop_trip') : 'Are you sure you want to stop this trip? This will end GPS broadcasting for this journey.';
    if (!confirm(confirmPrompt)) {
        return;
    }

    // Stop GPS hardware watcher
    stopGeolocationTracking();

    try {
        const response = await fetch('/driver/stop-trip', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ trip_id: tripId })
        });

        const data = await response.json();

        if (data.success) {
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

/**
 * Start HTML5 Device Geolocation Watcher
 */
function startGeolocationTracking() {
    if (!('geolocation' in navigator)) {
        displayGpsError(typeof t === 'function' ? t('gps_not_supported') : 'Geolocation API is not supported by your browser or smartphone.');
        return;
    }

    const badge = document.getElementById('gpsConnectionStatus');
    if (badge) {
        badge.className = 'badge badge-primary';
        badge.innerText = typeof t === 'function' ? t('disp_status_acquiring') : 'Acquiring GPS Fix...';
    }

    const options = {
        enableHighAccuracy: true, // Use GPS satellite sensor over WiFi triangulation
        maximumAge: 3000,         // Cache max 3 seconds
        timeout: 10000            // Timeout if no fix within 10s
    };

    watchId = navigator.geolocation.watchPosition(
        onLocationSuccess,
        onLocationError,
        options
    );
}

/**
 * Stop Geolocation Watcher
 */
function stopGeolocationTracking() {
    if (watchId !== null) {
        navigator.geolocation.clearWatch(watchId);
        watchId = null;
    }
    if (simInterval) {
        clearInterval(simInterval);
        simInterval = null;
    }
}

/**
 * Geolocation Success Callback
 */
function onLocationSuccess(position) {
    const lat = position.coords.latitude;
    const lon = position.coords.longitude;
    const accuracy = Math.round(position.coords.accuracy);
    // Convert speed from m/s to km/h (if available)
    const rawSpeed = position.coords.speed;
    const speedKmh = (rawSpeed !== null && rawSpeed > 0) ? (rawSpeed * 3.6).toFixed(1) : '0.0';
    const heading = position.coords.heading || 0.0;

    // Update Telemetry Display in UI (Numeric coordinates remain standard digits for hardware accuracy)
    document.getElementById('dispGpsLat').innerText = lat.toFixed(6);
    document.getElementById('dispGpsLon').innerText = lon.toFixed(6);
    document.getElementById('dispGpsSpeed').innerHTML = `${speedKmh} <small>km/h</small>`;
    document.getElementById('dispGpsAccuracy').innerHTML = `&plusmn; ${accuracy} <small>m</small>`;

    // Hide any error alerts
    document.getElementById('driverGpsError').style.display = 'none';

    const badge = document.getElementById('gpsConnectionStatus');
    if (badge) {
        badge.className = 'badge badge-success pulse-badge';
        badge.innerText = typeof t === 'function' ? t('disp_status_transmitting') : 'Transmitting GPS';
    }

    // Throttle transmission to server (at most once every 3 seconds)
    const now = Date.now();
    if (now - lastSentTime >= SEND_INTERVAL_MS) {
        lastSentTime = now;
        sendLocationToBackend(lat, lon, parseFloat(speedKmh), heading);
    }
}

/**
 * Geolocation Error Callback
 */
function onLocationError(error) {
    let errorMsg = '';

    switch (error.code) {
        case error.PERMISSION_DENIED:
            errorMsg = typeof t === 'function' ? t('gps_permission_denied') : 'Location permission was denied. Please allow location access in your browser or phone settings.';
            break;
        case error.POSITION_UNAVAILABLE:
            errorMsg = typeof t === 'function' ? t('gps_position_unavailable') : 'GPS location is unavailable. Ensure your phone’s Location/GPS toggle is turned ON.';
            break;
        case error.TIMEOUT:
            errorMsg = typeof t === 'function' ? t('gps_timeout') : 'GPS signal request timed out. Attempting to re-acquire fix...';
            break;
        default:
            errorMsg = typeof t === 'function' ? t('gps_unknown_error') : 'An unknown GPS error occurred (' + error.message + ').';
            break;
    }

    displayGpsError(errorMsg);
}

/**
 * Display GPS Error Notice
 */
function displayGpsError(message) {
    const errorBox = document.getElementById('driverGpsError');
    const errorText = document.getElementById('driverGpsErrorText');
    const badge = document.getElementById('gpsConnectionStatus');
    const log = document.getElementById('gpsStatusMessage');

    if (errorBox) errorBox.style.display = 'flex';
    if (errorText) errorText.innerText = message;
    if (badge) {
        badge.className = 'badge badge-danger';
        badge.innerText = typeof t === 'function' ? t('disp_status_denied') : 'GPS Inactive / Denied';
    }
    if (log) {
        log.innerText = `[GPS Warning]: ${message}`;
    }
}

/**
 * Transmit Coordinates to Backend API
 */
async function sendLocationToBackend(lat, lon, speed, heading) {
    if (!window.ACTIVE_TRIP) return;

    try {
        const tripId = window.ACTIVE_TRIP.id || window.ACTIVE_TRIP.tripId;
        const busId = window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id;

        if (!tripId || !busId) {
            console.warn('[GPS] Missing trip or bus id from active trip context:', window.ACTIVE_TRIP);
            return;
        }

        const payload = {
            trip_id: tripId,
            bus_id: busId,
            latitude: lat,
            longitude: lon,
            speed: speed,
            heading: heading
        };

        const response = await fetch('/driver/update-location', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });

        const data = await response.json();

        if (data.success) {
            pointsSentCount++;
            const suffix = typeof t === 'function' ? t('points_sent_suffix') : 'Points Sent';
            document.getElementById('dispPointsCount').innerText = `${pointsSentCount} ${suffix}`;
            const now = new Date().toLocaleTimeString();
            document.getElementById('gpsStatusMessage').innerText = `[${now}] Broadcast OK: ${lat.toFixed(5)}, ${lon.toFixed(5)} (${speed} km/h)`;
        } else {
            console.warn('[Telemetry broadcast warning]:', data.error);
        }
    } catch (err) {
        console.error('[Network broadcast error]:', err);
        document.getElementById('gpsStatusMessage').innerText = `[Network Error]: Retrying telemetry broadcast...`;
    }
}

/**
 * College Presentation / Indoor Demo Simulation Mode
 */
function toggleSimulation() {
    const btn = document.getElementById('btnToggleSim');
    const btnText = document.getElementById('simBtnText');

    if (simInterval) {
        // Stop simulation
        clearInterval(simInterval);
        simInterval = null;
        btn.classList.remove('btn-primary');
        btn.classList.add('btn-outline-primary');
        btnText.innerText = typeof t === 'function' ? t('btn_start_sim') : 'Start Presentation Simulation';
        document.getElementById('gpsStatusMessage').innerText = typeof t === 'function' ? t('sim_paused') : 'Simulation paused. Waiting for real GPS or resume.';
    } else {
        // Start simulation
        btn.classList.remove('btn-outline-primary');
        btn.classList.add('btn-primary');
        btnText.innerText = typeof t === 'function' ? t('btn_stop_sim') : 'Stop Simulation';
        simIndex = 0;

        const routeName = (window.ACTIVE_TRIP && (window.ACTIVE_TRIP.routeName || window.ACTIVE_TRIP.route_name)) || 'Active Route';
        const simPrefix = typeof t === 'function' ? t('sim_running_along') : 'Presentation simulation running along ';
        document.getElementById('gpsStatusMessage').innerText = `${simPrefix}${routeName}...`;

        // Fire first point immediately
        stepSimulation();

        // Step every 4 seconds
        simInterval = setInterval(stepSimulation, 4000);
    }
}

function stepSimulation() {
    if (!window.ACTIVE_TRIP) return;

    const coords = getActiveSimulationCoordinates();
    const coord = coords[simIndex % coords.length];
    simIndex = (simIndex + 1) % coords.length;

    // Simulate jitter/variance
    const jitterLat = coord.lat + (Math.random() - 0.5) * 0.0004;
    const jitterLon = coord.lon + (Math.random() - 0.5) * 0.0004;
    const speed = coord.speed + Math.floor((Math.random() - 0.5) * 4);

    document.getElementById('dispGpsLat').innerText = jitterLat.toFixed(6);
    document.getElementById('dispGpsLon').innerText = jitterLon.toFixed(6);
    document.getElementById('dispGpsSpeed').innerHTML = `${speed} <small>km/h</small>`;
    document.getElementById('dispGpsAccuracy').innerHTML = `&plusmn; 5 <small>m (Sim)</small>`;

    const badge = document.getElementById('gpsConnectionStatus');
    if (badge) {
        badge.className = 'badge badge-success pulse-badge';
        badge.innerText = typeof t === 'function' ? t('disp_status_simulating') : 'Simulating Telemetry';
    }

    sendLocationToBackend(jitterLat, jitterLon, speed, 180.0);
}
