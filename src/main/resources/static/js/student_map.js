/**
 * TRANSITX-Real-Time bus Tracking and ETA System
 * Student Dashboard - Leaflet Map & Live Tracking Script
 *
 * Responsibilities:
 * 1. Initialize Leaflet map with OpenStreetMap tiles.
 * 2. Fetch and render bus route path and sequential bus stop markers.
 * 3. Periodically poll for latest GPS bus telemetry (lat, lon, speed, heading).
 * 4. Smoothly update bus marker location on the map.
 * 5. Handle GPS failures, offline states, and stale data alerts gracefully.
 * 6. Calculate and display approximate ETA and distance to selected stops using Haversine formula.
 */

// Global State
let map = null;
let busMarker = null;
let stopMarkers = [];
let routePolyline = null;
let currentBusId = null;
let currentRouteId = null;
let currentRouteStops = [];
let selectedTargetStopId = null;
let pollingInterval = null;
let lastKnownLocation = null;

// Destination-Based Route Selection State
let selectedDestination = '';
let selectedBoardingPoint = '';
let currentResolvedRoute = null;
let currentDirection = 'forward'; // 'forward' = Towards PESITM Campus, 'reverse' = Towards Destination

// Directory of the 5 Registered College Routes
const ROUTE_DIRECTORY = {
    1: {
        id: 1,
        name: 'Route 1: Shivamogga KSRTC to PESITM Campus',
        shortName: 'Shivamogga KSRTC to PESITM Campus',
        source: 'Shivamogga KSRTC Bus Stand',
        destination: 'PESITM Campus',
        defaultBusId: 1
    },
    2: {
        id: 2,
        name: 'Route 2: Railway Station to PESITM Campus',
        shortName: 'Railway Station to PESITM Campus',
        source: 'Shivamogga Town Railway Station',
        destination: 'PESITM Campus',
        defaultBusId: 2
    },
    3: {
        id: 3,
        name: 'Route 3: Vidyanagar to PESITM Campus',
        shortName: 'Vidyanagar to PESITM Campus',
        source: 'Vidyanagar',
        destination: 'PESITM Campus',
        defaultBusId: 3
    },
    4: {
        id: 4,
        name: 'Route 4: Arenakoppa to PESITM Campus',
        shortName: 'Arenakoppa to PESITM Campus',
        source: 'Arenakoppa',
        destination: 'PESITM Campus',
        defaultBusId: 4
    },
    5: {
        id: 5,
        name: 'Route 5: Bhadravathi to PESITM Campus',
        shortName: 'Bhadravathi to PESITM Campus',
        source: 'Bhadravathi',
        destination: 'PESITM Campus',
        defaultBusId: 5
    },
    6: {
        id: 6,
        name: 'Route 6: Tiptur to PESITM Campus',
        shortName: 'Tiptur to PESITM Campus',
        source: 'Tiptur (Manchenahalli Cross)',
        destination: 'PESITM Campus',
        defaultBusId: 6
    }
};

const EXTERNAL_DESTINATIONS = [
    { value: 'Shivamogga KSRTC Bus Stand', label: 'Shivamogga KSRTC Bus Stand', routeId: 1 },
    { value: 'Shivamogga Town Railway Station', label: 'Shivamogga Town Railway Station', routeId: 2 },
    { value: 'Vidyanagar', label: 'Vidyanagar', routeId: 3 },
    { value: 'Arenakoppa', label: 'Arenakoppa', routeId: 4 },
    { value: 'Bhadravathi', label: 'Bhadravathi', routeId: 5 },
    { value: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', label: 'Tiptur (Manchenahalli Cross)', routeId: 6 },
    { value: 'Tiptur', label: 'Tiptur', routeId: 6 }
];

const ALL_STATIONS = [
    { value: 'Shivamogga KSRTC Bus Stand', label: 'Shivamogga KSRTC Bus Stand' },
    { value: 'Shivamogga Town Railway Station', label: 'Shivamogga Town Railway Station' },
    { value: 'Vidyanagar', label: 'Vidyanagar' },
    { value: 'Arenakoppa', label: 'Arenakoppa' },
    { value: 'Bhadravathi', label: 'Bhadravathi' },
    { value: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', label: 'Tiptur (Manchenahalli Cross)' },
    { value: 'PESITM Campus', label: 'PESITM Campus' }
];

// Default Map Center: PESITM Campus, Sagar Road, Shivamogga (Shimoga)
const PESIT_DEFAULT_COORDS = [13.96150000, 75.50820000];
const DEFAULT_ZOOM = 13;

// Embedded Instant Fallback Route Stops (Ensures stops load with 0ms delay even offline or on cellular lag)
const FALLBACK_ROUTE_STOPS = {
    1: [
        { id: 19, stopName: 'Shivamogga KSRTC Central Stand', stopOrder: 1, latitude: 13.92899, longitude: 75.56806 },
        { id: 20, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 2, latitude: 13.935, longitude: 75.5715 },
        { id: 21, stopName: 'Mahaveer Circle (Durgigudi)', stopOrder: 3, latitude: 13.9328, longitude: 75.563 },
        { id: 22, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 23, stopName: 'Navule Bypass / Ring Road Junction', stopOrder: 5, latitude: 13.9511, longitude: 75.535 },
        { id: 24, stopName: 'Kotegangoor Post', stopOrder: 6, latitude: 13.9575, longitude: 75.5195 },
        { id: 25, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 7, latitude: 13.9615, longitude: 75.5082 }
    ],
    2: [
        { id: 26, stopName: 'Shivamogga Town Railway Station', stopOrder: 1, latitude: 13.9438, longitude: 75.5836 },
        { id: 27, stopName: 'Vinobhanagar Main Road', stopOrder: 2, latitude: 13.9492, longitude: 75.5592 },
        { id: 28, stopName: 'APMC Market Yard (Sagar Road)', stopOrder: 3, latitude: 13.94091, longitude: 75.54996 },
        { id: 29, stopName: 'Alkola Circle', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 30, stopName: 'Navule Gate', stopOrder: 5, latitude: 13.9511, longitude: 75.535 },
        { id: 31, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 6, latitude: 13.9615, longitude: 75.5082 }
    ],
    3: [
        { id: 32, stopName: 'Vidyanagar B.H. Road', stopOrder: 1, latitude: 13.912, longitude: 75.578 },
        { id: 33, stopName: 'Shivamogga KSRTC Central Stand', stopOrder: 2, latitude: 13.92899, longitude: 75.56806 },
        { id: 34, stopName: 'Gopi Circle', stopOrder: 3, latitude: 13.935, longitude: 75.5715 },
        { id: 35, stopName: 'Alkola Circle', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 36, stopName: 'Kotegangoor Post', stopOrder: 5, latitude: 13.9575, longitude: 75.5195 },
        { id: 37, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 6, latitude: 13.9615, longitude: 75.5082 }
    ],
    4: [
        { id: 38, stopName: 'Arenakoppa', stopOrder: 1, latitude: 14.0473671, longitude: 75.4554596 },
        { id: 39, stopName: 'Ayanur Bus Stand (NH-206)', stopOrder: 2, latitude: 14.0152, longitude: 75.4523 },
        { id: 40, stopName: 'Haramaghatta Cross (Sagar Road)', stopOrder: 3, latitude: 13.9918, longitude: 75.4782 },
        { id: 41, stopName: 'Navule Bypass Junction', stopOrder: 4, latitude: 13.972, longitude: 75.498 },
        { id: 42, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 5, latitude: 13.9615, longitude: 75.5082 }
    ],
    5: [
        { id: 43, stopName: 'Bhadravathi (Hutha Colony / B.H. Road)', stopOrder: 1, latitude: 13.852685, longitude: 75.7148728 },
        { id: 44, stopName: 'Bhadravathi KSRTC Bus Stand', stopOrder: 2, latitude: 13.8435, longitude: 75.7032 },
        { id: 45, stopName: 'Nidige Industrial Area Cross', stopOrder: 3, latitude: 13.882, longitude: 75.642 },
        { id: 46, stopName: 'Vidyanagar Junction (B.H. Road)', stopOrder: 4, latitude: 13.912, longitude: 75.578 },
        { id: 47, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 5, latitude: 13.935, longitude: 75.5715 },
        { id: 48, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 6, latitude: 13.9474, longitude: 75.5433 },
        { id: 49, stopName: 'Navule Bypass Junction', stopOrder: 7, latitude: 13.9511, longitude: 75.535 },
        { id: 50, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 8, latitude: 13.9615, longitude: 75.5082 }
    ],
    6: [
        { id: 101, stopName: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', stopOrder: 1, latitude: 13.2225083, longitude: 76.50924 },
        { id: 102, stopName: 'Tiptur KSRTC Bus Stand (B.H. Road)', stopOrder: 2, latitude: 13.2562, longitude: 76.4785 },
        { id: 103, stopName: 'Arsikere KSRTC Bus Stand', stopOrder: 3, latitude: 13.3130, longitude: 76.2570 },
        { id: 104, stopName: 'Banavara Junction (NH-69)', stopOrder: 4, latitude: 13.4150, longitude: 76.1680 },
        { id: 105, stopName: 'Kadur KSRTC Bus Stand', stopOrder: 5, latitude: 13.5530, longitude: 76.0120 },
        { id: 106, stopName: 'Birur Junction (B.H. Road)', stopOrder: 6, latitude: 13.6080, longitude: 75.9720 },
        { id: 107, stopName: 'Tarikere Town Bus Stand', stopOrder: 7, latitude: 13.7120, longitude: 75.8150 },
        { id: 108, stopName: 'Bhadravathi (Hutha Colony / B.H. Road)', stopOrder: 8, latitude: 13.852685, longitude: 75.7148728 },
        { id: 109, stopName: 'Bhadravathi KSRTC Bus Stand', stopOrder: 9, latitude: 13.8435, longitude: 75.7032 },
        { id: 110, stopName: 'Nidige Industrial Area Cross', stopOrder: 10, latitude: 13.8820, longitude: 75.6420 },
        { id: 111, stopName: 'Vidyanagar Junction (Shivamogga)', stopOrder: 11, latitude: 13.9120, longitude: 75.5780 },
        { id: 112, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 12, latitude: 13.9350, longitude: 75.5715 },
        { id: 113, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 13, latitude: 13.9474, longitude: 75.5433 },
        { id: 114, stopName: 'Navule Bypass / Ring Road Junction', stopOrder: 14, latitude: 13.9511, longitude: 75.5350 },
        { id: 115, stopName: 'Kotegangoor Post', stopOrder: 15, latitude: 13.9575, longitude: 75.5195 },
        { id: 116, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 16, latitude: 13.9615, longitude: 75.5082 }
    ]
};

// Immediate Boot Handler: Runs whether DOMContentLoaded has already fired or not
function bootStudentDashboard() {
    console.log('[TRANSITX] Booting Student Dashboard...');
    try {
        initLeafletMap();
    } catch (e) {
        console.warn('initLeafletMap notice:', e);
    }
    try {
        restoreSavedAlarm();
    } catch (e) {
        console.warn('restoreSavedAlarm notice:', e);
    }
    try {
        initDestinationRouteSelector();
    } catch (e) {
        console.warn('initDestinationRouteSelector notice:', e);
    }
}

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootStudentDashboard);
} else {
    // DOM already loaded - execute immediately!
    bootStudentDashboard();
}

/**
 * Populate all stations in dropdown without destroying existing options
 */
function ensureDropdownStations(selectEl, defaultVal, placeholder) {
    if (!selectEl) return;
    if (selectEl.options.length <= 1) {
        selectEl.innerHTML = `<option value="" disabled>${placeholder}</option>`;
        ALL_STATIONS.forEach(st => {
            const opt = document.createElement('option');
            opt.value = st.value;
            opt.textContent = st.label;
            selectEl.appendChild(opt);
        });
    }
    if (defaultVal && !selectEl.value) {
        selectEl.value = defaultVal;
    }
}

/**
 * Handle Direct Route Selection by Student (Requirement 4)
 * Allows students to choose an available route created by Admin
 */
async function onStudentRouteSelect(routeId) {
    console.log('[TRANSITX] onStudentRouteSelect:', routeId);
    if (!routeId) return;
    const rId = parseInt(routeId);
    currentRouteId = rId;

    // 1. Locate Route Data from window.ALL_ROUTES or fetch from backend
    let routeData = null;
    if (window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        routeData = window.ALL_ROUTES.find(r => r.id === rId);
    }

    // Fallback if not found in memory
    if (!routeData) {
        try {
            const resp = await fetch(`/api/routes/${rId}`);
            const data = await resp.json();
            if (data.success && data.route) {
                routeData = data.route;
            }
        } catch (e) {
            console.warn('[Error fetching route metadata]:', e);
        }
    }

    const routeName = routeData ? (routeData.routeName || routeData.name) : `Route ${rId}`;
    const startPoint = routeData ? (routeData.startingPoint || routeData.source || 'Starting Point') : 'Starting Point';
    const destination = routeData ? (routeData.destination || 'PESITM Campus') : 'PESITM Campus';
    const busId = routeData && routeData.assignedBusId ? routeData.assignedBusId : (ROUTE_DIRECTORY[rId] ? ROUTE_DIRECTORY[rId].defaultBusId : rId);
    const busNumber = routeData && routeData.assignedBusNumber ? routeData.assignedBusNumber : (routeData && routeData.busNumber ? routeData.busNumber : `Bus #${busId}`);
    const busName = routeData && routeData.assignedBusName ? routeData.assignedBusName : 'College Express';
    const driverName = routeData && routeData.assignedDriverName ? routeData.assignedDriverName : 'Assigned Driver';
    const driverPhone = routeData && routeData.assignedDriverPhone ? routeData.assignedDriverPhone : '';
    const departureTime = routeData && routeData.departureTime ? routeData.departureTime : '08:00 AM';
    const arrivalTime = routeData && routeData.estimatedArrivalTime ? routeData.estimatedArrivalTime : '09:00 AM';

    currentBusId = busId;

    // 2. Update Bus and Driver Details Display Cards
    const dispBusNum = document.getElementById('dispBusNumber');
    const dispBName = document.getElementById('dispBusName');
    const dispRName = document.getElementById('dispRouteName');
    const dispDName = document.getElementById('dispDriverName');
    const dispDPhone = document.getElementById('dispDriverPhone');
    const dispDPhoneLink = document.getElementById('dispDriverPhoneLink');

    if (dispBusNum) dispBusNum.innerText = busNumber;
    if (dispBName) dispBName.innerText = busName;
    if (dispRName) dispRName.innerText = routeName;
    if (dispDName) dispDName.innerText = driverName;
    if (dispDPhone) dispDPhone.innerText = driverPhone || 'Available on duty';
    if (dispDPhoneLink && driverPhone) dispDPhoneLink.href = `tel:${driverPhone}`;

    // Update underlying busSelect
    const busSelect = document.getElementById('busSelect');
    if (busSelect) {
        busSelect.value = String(busId);
    }

    // 3. Fetch all stops belonging to this route
    let stops = null;
    try {
        const stopsResp = await fetch(`/api/routes/${rId}/stops`);
        const stopsData = await stopsResp.json();
        if (stopsData && stopsData.success && stopsData.stops && stopsData.stops.length > 0) {
            stops = stopsData.stops;
        }
    } catch (e) {
        console.warn('[Error fetching route stops]:', e);
    }

    if (!stops || stops.length === 0) {
        if (routeData && routeData.stops && routeData.stops.length > 0) {
            stops = routeData.stops;
        } else if (FALLBACK_ROUTE_STOPS && FALLBACK_ROUTE_STOPS[rId]) {
            stops = JSON.parse(JSON.stringify(FALLBACK_ROUTE_STOPS[rId]));
        }
    }

    if (stops && stops.length > 0) {
        stops.forEach((s, idx) => {
            s.displayOrder = s.stopOrder != null ? s.stopOrder : (idx + 1);
        });
        currentRouteStops = stops;
        window.currentRouteStops = stops;
        window.activeRouteStopsForward = JSON.parse(JSON.stringify(stops));
        currentDirection = 'forward';
    }

    // 4. Update Boarding Point Dropdown (#boardingPointSelect) with ONLY this route's stops
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (boardingSelect && stops && stops.length > 0) {
        boardingSelect.innerHTML = '<option value="" disabled>-- Select Your Boarding Stop --</option>';
        stops.forEach((s, idx) => {
            const opt = document.createElement('option');
            opt.value = s.stopName || s.stop_name;
            opt.dataset.stopId = s.id;
            opt.innerText = `Stop #${s.displayOrder || (idx + 1)}: ${s.stopName || s.stop_name}`;
            boardingSelect.appendChild(opt);
        });
        boardingSelect.selectedIndex = 1;
        selectedBoardingPoint = boardingSelect.value;
    }

    // Update Destination Dropdown
    const destSelect = document.getElementById('destinationSelect');
    if (destSelect) {
        destSelect.innerHTML = `<option value="${escapeHtml(destination)}" selected>${escapeHtml(destination)}</option>`;
        selectedDestination = destination;
    }

    // 5. Update Route Confirmation Box
    const confirmBox = document.getElementById('routeConfirmationBox');
    const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
    const directionBadge = document.getElementById('routeDirectionBadge');
    if (confirmBox) confirmBox.style.display = 'flex';
    if (confirmSubtitle) confirmSubtitle.innerText = `${routeName} [Bus: ${busNumber}]`;
    if (directionBadge) directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${destination}`;

    currentResolvedRoute = {
        routeId: rId,
        direction: 'forward',
        routeName: routeName,
        busId: busId,
        source: startPoint,
        destination: destination,
        departureTime: departureTime,
        estimatedArrivalTime: arrivalTime
    };
    window.currentResolvedRoute = currentResolvedRoute;

    // 6. Clear old map layers and re-render Timeline and Map
    clearRouteAndStops();

    if (stops && stops.length > 0) {
        renderTransitStationTimeline(stops, routeName);
        renderRouteStopsTimeline(stops);
        populateStopDropdown(stops);
        populateAlarmStopDropdown(stops);
        renderRouteStops(stops);
        renderRoutePolyline(stops);

        // Select the first stop (or boarding stop) for ETA calculation
        const firstStopId = stops[0].id;
        selectStopForEta(firstStopId);
    }

    // 7. Start live GPS polling
    if (pollingInterval) {
        clearInterval(pollingInterval);
        pollingInterval = null;
    }
    pollBusLocation(true);
    pollingInterval = setInterval(() => {
        pollBusLocation(false);
    }, 3000);

    showToast(`Loaded ${routeName} (Bus: ${busNumber})`);
}
window.onStudentRouteSelect = onStudentRouteSelect;

/**
 * Initialize Destination-Based Route Selector with intelligent defaults
 */
function initDestinationRouteSelector() {
    const routeSelect = document.getElementById('routeDropdownSelect');
    if (routeSelect && window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        // Auto-select Route 6 if available (or Route 1)
        const defaultRoute = window.ALL_ROUTES.find(r => r.id === 6) || window.ALL_ROUTES[0];
        if (defaultRoute) {
            routeSelect.value = String(defaultRoute.id);
            onStudentRouteSelect(defaultRoute.id);
            return;
        }
    }

    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (!destSelect || !boardingSelect) return;

    ensureDropdownStations(boardingSelect, 'Shivamogga KSRTC Bus Stand', 'From Station');
    ensureDropdownStations(destSelect, 'PESITM Campus', 'To Station');

    boardingSelect.disabled = false;
    destSelect.disabled = false;

    selectedBoardingPoint = boardingSelect.value || 'Shivamogga KSRTC Bus Stand';
    selectedDestination = destSelect.value || 'PESITM Campus';

    boardingSelect.value = selectedBoardingPoint;
    destSelect.value = selectedDestination;

    checkAndResolveRoute();
    trackSelectedRouteBus();
}

/**
 * Helper to ensure an option exists inside a select element
 */
function ensureOptionExists(selectEl, value, text, stopId) {
    if (!selectEl) return null;
    for (let i = 0; i < selectEl.options.length; i++) {
        if (selectEl.options[i].value === value) {
            return selectEl.options[i];
        }
    }
    const opt = document.createElement('option');
    opt.value = value;
    opt.innerText = text || value;
    if (stopId) opt.dataset.stopId = stopId;
    selectEl.appendChild(opt);
    return opt;
}

/**
 * Handle Destination Selection Change (Field A: To)
 */
function onDestinationChange(dest) {
    selectedDestination = dest;
    const destSelect = document.getElementById('destinationSelect');
    if (destSelect && destSelect.value !== dest) {
        destSelect.value = dest;
    }
    // If in return journey (Campus -> Town), dest is the student's chosen drop-off stop
    if (currentDirection === 'reverse') {
        const selectedOpt = destSelect ? destSelect.options[destSelect.selectedIndex] : null;
        if (selectedOpt && selectedOpt.dataset && selectedOpt.dataset.stopId) {
            selectStopForEta(parseInt(selectedOpt.dataset.stopId));
        } else if (currentRouteStops && currentRouteStops.length > 0) {
            const match = currentRouteStops.find(s => (s.stopName || s.stop_name) === dest);
            if (match) selectStopForEta(match.id);
        }
        const directionBadge = document.getElementById('routeDirectionBadge');
        if (directionBadge) {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-left-long"></i> Towards ${dest} (Return Journey)`;
        }
    } else {
        checkAndResolveRoute();
    }
    trackSelectedRouteBus();
}

/**
 * Handle Boarding Point Selection Change (Field B: From)
 */
function onBoardingPointChange(point) {
    selectedBoardingPoint = point;
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (boardingSelect) {
        const selectedOpt = boardingSelect.options[boardingSelect.selectedIndex];
        if (selectedOpt && selectedOpt.dataset && selectedOpt.dataset.stopId) {
            const stopId = parseInt(selectedOpt.dataset.stopId);
            selectStopForEta(stopId);
        } else if (currentRouteStops && currentRouteStops.length > 0) {
            const match = currentRouteStops.find(s => (s.stopName || s.stop_name) === point);
            if (match) {
                selectStopForEta(match.id);
            }
        }
    }
    showToast(`Selected Boarding Stop: ${point}`);
}

/**
 * Swap From and To locations (Where is My Train Style)
 * Supports bidirectional swapping:
 * Forward: Town / Stop ➔ PESITM Campus
 * Reverse: PESITM Campus ➔ Town / Stop (Return Journey)
 */
function swapFromAndTo() {
    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (!destSelect || !boardingSelect) return;

    const swapBtn = document.getElementById('wmtSwapBtn');
    if (swapBtn) {
        swapBtn.classList.add('swap-spinning');
        setTimeout(() => swapBtn.classList.remove('swap-spinning'), 400);
    }

    const currentFrom = (boardingSelect.value || selectedBoardingPoint || '').trim();
    const currentTo = (destSelect.value || selectedDestination || '').trim();

    // Determine current route context
    const rId = currentRouteId || 6;
    const routeObj = (window.ALL_ROUTES && window.ALL_ROUTES.length > 0)
        ? window.ALL_ROUTES.find(r => r.id === rId)
        : null;

    const rName = routeObj ? (routeObj.routeName || `Route ${rId}`) : (currentResolvedRoute ? currentResolvedRoute.routeName : `Route ${rId}`);
    const busNum = (routeObj && routeObj.assignedBusNumber) ? routeObj.assignedBusNumber : (currentResolvedRoute ? (currentResolvedRoute.busNumber || 'Bus #6') : 'Bus #6');

    // Retrieve active route stops list (prefer original forward list if saved)
    let stops = window.activeRouteStopsForward && window.activeRouteStopsForward.length > 0
        ? window.activeRouteStopsForward
        : (currentRouteStops && currentRouteStops.length > 0 ? currentRouteStops : null);

    if (!window.activeRouteStopsForward && stops) {
        window.activeRouteStopsForward = JSON.parse(JSON.stringify(stops));
    }

    // Toggle journey direction
    currentDirection = (currentDirection === 'forward') ? 'reverse' : 'forward';

    const campusName = (routeObj && routeObj.destination)
        ? routeObj.destination
        : (currentTo.toLowerCase().includes('campus') ? currentTo : 'PESITM Campus, Sagar Road');

    if (currentDirection === 'reverse') {
        // ====================================================================
        // RETURN JOURNEY: PESITM Campus ➔ Student Drop-off Stop
        // ====================================================================
        // 1. From (boardingPointSelect) becomes Campus
        boardingSelect.innerHTML = `<option value="${escapeHtml(campusName)}" selected>${escapeHtml(campusName)}</option>`;
        boardingSelect.value = campusName;
        selectedBoardingPoint = campusName;
        window.selectedBoardingPoint = campusName;

        // 2. To (destinationSelect) gets list of stops on route
        destSelect.innerHTML = '<option value="" disabled>-- Select Your Drop-off Stop --</option>';
        if (stops && stops.length > 0) {
            stops.forEach((s, idx) => {
                const opt = document.createElement('option');
                opt.value = s.stopName || s.stop_name;
                opt.dataset.stopId = s.id;
                opt.innerText = `Stop #${s.displayOrder || (idx + 1)}: ${s.stopName || s.stop_name}`;
                destSelect.appendChild(opt);
            });

            // Match previous from-value if it was a stop, else default to first stop
            let targetStop = stops.find(s => (s.stopName || s.stop_name) === currentFrom) || stops[0];
            destSelect.value = targetStop.stopName || targetStop.stop_name;
            selectedDestination = destSelect.value;
            window.selectedDestination = selectedDestination;
        } else {
            ensureOptionExists(destSelect, currentFrom, currentFrom);
            destSelect.value = currentFrom;
            selectedDestination = currentFrom;
            window.selectedDestination = currentFrom;
        }

        // 3. Update route confirmation banner
        const confirmBox = document.getElementById('routeConfirmationBox');
        const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
        const directionBadge = document.getElementById('routeDirectionBadge');
        if (confirmBox) confirmBox.style.display = 'flex';
        if (confirmSubtitle) confirmSubtitle.innerText = `${rName} [Bus: ${busNum}] (Return Journey)`;
        if (directionBadge) {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-left-long"></i> Towards ${selectedDestination} (Return Journey)`;
            directionBadge.style.background = '#fef3c7';
            directionBadge.style.color = '#92400e';
            directionBadge.style.borderColor = '#fde68a';
        }

        // 4. Reverse Timeline to show journey departing from Campus in the evening
        if (stops && stops.length > 0) {
            const returnStops = JSON.parse(JSON.stringify(stops)).reverse();
            returnStops.forEach((s, idx) => {
                s.displayOrder = idx + 1;
            });
            currentRouteStops = returnStops;
            window.currentRouteStops = returnStops;

            renderTransitStationTimeline(returnStops, `${rName} (Return Journey to Town)`);
            renderRouteStopsTimeline(returnStops);
            renderRouteStops(returnStops);
            renderRoutePolyline(returnStops);

            const selectedOpt = destSelect.options[destSelect.selectedIndex];
            if (selectedOpt && selectedOpt.dataset && selectedOpt.dataset.stopId) {
                selectStopForEta(parseInt(selectedOpt.dataset.stopId));
            } else {
                selectStopForEta(returnStops[returnStops.length - 1].id);
            }
        }

        showToast(`Swapped: Now heading from Campus ➔ ${selectedDestination}`);

    } else {
        // ====================================================================
        // FORWARD JOURNEY: Student Boarding Stop ➔ PESITM Campus
        // ====================================================================
        // 1. From (boardingPointSelect) gets list of stops on route
        boardingSelect.innerHTML = '<option value="" disabled>-- Select Your Boarding Stop --</option>';
        if (stops && stops.length > 0) {
            stops.forEach((s, idx) => {
                const opt = document.createElement('option');
                opt.value = s.stopName || s.stop_name;
                opt.dataset.stopId = s.id;
                opt.innerText = `Stop #${s.displayOrder || (idx + 1)}: ${s.stopName || s.stop_name}`;
                boardingSelect.appendChild(opt);
            });

            // Match previous to-value if it was a stop, else default to first stop
            let targetStop = stops.find(s => (s.stopName || s.stop_name) === currentTo) || stops[0];
            boardingSelect.value = targetStop.stopName || targetStop.stop_name;
            selectedBoardingPoint = boardingSelect.value;
            window.selectedBoardingPoint = selectedBoardingPoint;
        } else {
            ensureOptionExists(boardingSelect, currentTo, currentTo);
            boardingSelect.value = currentTo;
            selectedBoardingPoint = currentTo;
            window.selectedBoardingPoint = currentTo;
        }

        // 2. To (destinationSelect) becomes Campus
        destSelect.innerHTML = `<option value="${escapeHtml(campusName)}" selected>${escapeHtml(campusName)}</option>`;
        destSelect.value = campusName;
        selectedDestination = campusName;
        window.selectedDestination = campusName;

        // 3. Update route confirmation banner
        const confirmBox = document.getElementById('routeConfirmationBox');
        const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
        const directionBadge = document.getElementById('routeDirectionBadge');
        if (confirmBox) confirmBox.style.display = 'flex';
        if (confirmSubtitle) confirmSubtitle.innerText = `${rName} [Bus: ${busNum}]`;
        if (directionBadge) {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${campusName}`;
            directionBadge.style.background = '#ecfdf5';
            directionBadge.style.color = '#047857';
            directionBadge.style.borderColor = '#a7f3d0';
        }

        // 4. Restore Forward Timeline (Stop ➔ Campus)
        if (stops && stops.length > 0) {
            stops.forEach((s, idx) => {
                s.displayOrder = idx + 1;
            });
            currentRouteStops = stops;
            window.currentRouteStops = stops;

            renderTransitStationTimeline(stops, rName);
            renderRouteStopsTimeline(stops);
            renderRouteStops(stops);
            renderRoutePolyline(stops);

            const selectedOpt = boardingSelect.options[boardingSelect.selectedIndex];
            if (selectedOpt && selectedOpt.dataset && selectedOpt.dataset.stopId) {
                selectStopForEta(parseInt(selectedOpt.dataset.stopId));
            } else {
                selectStopForEta(stops[0].id);
            }
        }

        showToast(`Swapped: Now heading from ${selectedBoardingPoint} ➔ ${campusName}`);
    }

    trackSelectedRouteBus();
}

/**
 * Clear From Input
 */
function clearFromInput() {
    const sel = document.getElementById('boardingPointSelect');
    if (sel) {
        sel.value = '';
        selectedBoardingPoint = '';
        checkAndResolveRoute();
    }
}

/**
 * Clear To Input
 */
function clearToInput() {
    const sel = document.getElementById('destinationSelect');
    if (sel) {
        sel.value = '';
        selectedDestination = '';
        checkAndResolveRoute();
    }
}

/**
 * Voice Search Destination Handler
 */
let activeSpeechRecognition = null;

function toggleVoiceSearch() {
    const modal = document.getElementById('voiceSearchModal');
    if (modal) modal.classList.add('active');

    const statusTitle = document.getElementById('voiceStatusTitle');
    const transcriptText = document.getElementById('voiceTranscriptText');
    if (statusTitle) statusTitle.textContent = 'Listening for Stop Name...';
    if (transcriptText) transcriptText.textContent = 'Speak clearly (e.g. "KSRTC", "Vidyanagar", "Railway Station", "PESITM")';

    const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRec) {
        if (statusTitle) statusTitle.textContent = 'Voice input not supported';
        if (transcriptText) transcriptText.textContent = 'Please tap your destination from the quick buttons below:';
        return;
    }

    try {
        if (activeSpeechRecognition) {
            activeSpeechRecognition.abort();
        }
        activeSpeechRecognition = new SpeechRec();
        activeSpeechRecognition.lang = 'en-IN';
        activeSpeechRecognition.interimResults = true;

        activeSpeechRecognition.onresult = (event) => {
            let transcript = '';
            for (let i = event.resultIndex; i < event.results.length; i++) {
                transcript += event.results[i][0].transcript;
            }
            if (transcriptText) transcriptText.textContent = `You said: "${transcript}"`;

            const lower = transcript.toLowerCase();
            let matched = null;

            if (lower.includes('campus') || lower.includes('pes') || lower.includes('pesit')) {
                matched = 'PESITM Campus';
            } else if (lower.includes('ksrtc') || lower.includes('bus stand') || lower.includes('central')) {
                matched = 'Shivamogga KSRTC Bus Stand';
            } else if (lower.includes('railway') || lower.includes('station') || lower.includes('train')) {
                matched = 'Shivamogga Town Railway Station';
            } else if (lower.includes('vidya') || lower.includes('nagar')) {
                matched = 'Vidyanagar';
            } else if (lower.includes('arena') || lower.includes('koppa')) {
                matched = 'Arenakoppa';
            } else if (lower.includes('bhadra') || lower.includes('vathi')) {
                matched = 'Bhadravathi';
            } else if (lower.includes('tiptur') || lower.includes('manchen') || lower.includes('arsikere')) {
                matched = 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)';
            }

            if (matched) {
                if (statusTitle) statusTitle.innerHTML = `<span class="text-success"><i class="fa-solid fa-circle-check"></i> Found: ${matched}!</span>`;
                setTimeout(() => {
                    selectStopFromVoice(matched);
                }, 800);
            }
        };

        activeSpeechRecognition.onerror = (e) => {
            console.warn('Speech recognition error:', e.error);
            if (statusTitle) statusTitle.textContent = 'Could not hear clearly';
            if (transcriptText) transcriptText.textContent = 'Tap your destination from the quick chips below:';
        };

        activeSpeechRecognition.start();
    } catch (err) {
        console.warn('Voice start error:', err);
    }
}

function selectStopFromVoice(stopName) {
    console.log('[TRANSITX] selectStopFromVoice:', stopName);
    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');

    if (stopName === 'PESITM Campus') {
        if (destSelect) destSelect.value = 'PESITM Campus';
        selectedDestination = 'PESITM Campus';
        window.selectedDestination = 'PESITM Campus';
        if (boardingSelect && boardingSelect.value === 'PESITM Campus') {
            boardingSelect.value = 'Shivamogga KSRTC Bus Stand';
            selectedBoardingPoint = 'Shivamogga KSRTC Bus Stand';
            window.selectedBoardingPoint = 'Shivamogga KSRTC Bus Stand';
        }
    } else {
        if (boardingSelect) {
            boardingSelect.value = stopName;
            selectedBoardingPoint = stopName;
            window.selectedBoardingPoint = stopName;
        }
        if (destSelect) {
            destSelect.value = 'PESITM Campus';
            selectedDestination = 'PESITM Campus';
            window.selectedDestination = 'PESITM Campus';
        }
    }

    checkAndResolveRoute();
    closeAllModals();
    showToast(`Selected: ${selectedBoardingPoint} ➔ ${selectedDestination}`);
    trackSelectedRouteBus();
}

/* ========================================================= */
/* WMT SIDEBAR DRAWER & 10 FEATURES LOGIC                    */
/* ========================================================= */

function toggleSidebar(open) {
    const sidebar = document.getElementById('wmtSidebar');
    const overlay = document.getElementById('sidebarOverlay');
    if (!sidebar || !overlay) return;

    if (open) {
        sidebar.classList.add('active');
        overlay.classList.add('active');
    } else {
        sidebar.classList.remove('active');
        overlay.classList.remove('active');
    }
}

function closeAllModals() {
    document.querySelectorAll('.wmt-modal-backdrop').forEach(m => m.classList.remove('active'));
    toggleSidebar(false);
    if (activeSpeechRecognition) {
        try { activeSpeechRecognition.abort(); } catch (e) {}
    }
}

function showToast(msg) {
    const toast = document.getElementById('wmtToast');
    const msgEl = document.getElementById('wmtToastMsg');
    if (!toast || !msgEl) return;

    msgEl.textContent = msg;
    toast.classList.add('show');
    setTimeout(() => {
        toast.classList.remove('show');
    }, 3200);
}

// 1. Language
function openLanguageModal() {
    toggleSidebar(false);
    const m = document.getElementById('languageModal');
    if (m) m.classList.add('active');
}

function setLanguage(lang) {
    const badge = document.getElementById('sideBadgeLang');
    const checkEn = document.getElementById('langCheckEn');
    const checkKn = document.getElementById('langCheckKn');
    const checkHi = document.getElementById('langCheckHi');

    if (checkEn) checkEn.style.display = lang === 'en' ? 'inline-block' : 'none';
    if (checkKn) checkKn.style.display = lang === 'kn' ? 'inline-block' : 'none';
    if (checkHi) checkHi.style.display = lang === 'hi' ? 'inline-block' : 'none';

    if (badge) {
        badge.textContent = lang.toUpperCase();
    }

    localStorage.setItem('transitx_language', lang);
    closeAllModals();
    showToast(lang === 'kn' ? 'ಭಾಷೆ: ಕನ್ನಡಕ್ಕೆ ಬದಲಾಯಿಸಲಾಗಿದೆ' : (lang === 'hi' ? 'भाषा: हिन्दी सेट की गई' : 'Language set to English'));
}

// 2. Change light/dark mode
function toggleDarkMode() {
    const isDark = document.body.classList.toggle('dark-theme');
    localStorage.setItem('transitx_theme', isDark ? 'dark' : 'light');
    updateThemeBadge(isDark);
    showToast(isDark ? 'Dark theme enabled' : 'Light theme enabled');
}

function updateThemeBadge(isDark) {
    const badge = document.getElementById('sideThemeBadge');
    const icon = document.getElementById('darkThemeIcon');
    if (badge) {
        badge.innerHTML = isDark ? '<i class="fa-solid fa-moon"></i> Dark' : '<i class="fa-solid fa-sun"></i> Light';
    }
    if (icon) {
        icon.className = isDark ? 'fa-solid fa-moon text-indigo' : 'fa-solid fa-circle-half-stroke';
    }
}

// 3. Clear Recent Searches
function clearRecentSearches() {
    localStorage.removeItem('recent_bus_searches');
    toggleSidebar(false);
    showToast('Recent search history cleared successfully!');
}

// 4. Settings
function openSettingsModal() {
    toggleSidebar(false);
    const m = document.getElementById('settingsModal');
    if (m) m.classList.add('active');
}

function saveSettings() {
    const ringtone = document.getElementById('settingRingtone')?.value;
    const dist = document.getElementById('settingAlarmDist')?.value;
    const rate = document.getElementById('settingGpsRate')?.value;

    localStorage.setItem('transitx_settings', JSON.stringify({ ringtone, dist, rate }));
    closeAllModals();
    showToast('Settings saved successfully!');
}

// 5. Share App
function openShareModal() {
    toggleSidebar(false);
    const url = window.location.origin + '/';
    const box = document.getElementById('shareUrlBox');
    const wa = document.getElementById('shareWhatsappLink');
    if (box) box.textContent = url;
    if (wa) wa.href = `https://api.whatsapp.com/send?text=Track%20PESIT%20College%20Buses%20live%20on%20TRANSITX:%20${encodeURIComponent(url)}`;

    if (navigator.share) {
        navigator.share({
            title: 'TRANSITX Bus Tracking',
            text: 'Track PESIT College Buses live on OpenStreetMap with real-time ETA!',
            url: url
        }).catch(() => {
            const m = document.getElementById('shareModal');
            if (m) m.classList.add('active');
        });
    } else {
        const m = document.getElementById('shareModal');
        if (m) m.classList.add('active');
    }
}

function copyShareLink() {
    const url = window.location.origin + '/';
    navigator.clipboard.writeText(url).then(() => {
        closeAllModals();
        showToast('Link copied to clipboard!');
    }).catch(() => {
        showToast('Share URL: ' + url);
    });
}

// 6. Rate Us
let selectedRating = 5;

function openRateModal() {
    toggleSidebar(false);
    const m = document.getElementById('rateModal');
    if (m) m.classList.add('active');
}

function setStarRating(stars) {
    selectedRating = stars;
    const icons = document.querySelectorAll('#starRatingRow i');
    icons.forEach((ic, idx) => {
        if (idx < stars) {
            ic.classList.add('active');
        } else {
            ic.classList.remove('active');
        }
    });
}

function submitRating() {
    closeAllModals();
    showToast(`Thank you! Rated ${selectedRating} out of 5 stars ⭐`);
}

// 7. Report Issue
function openReportModal() {
    toggleSidebar(false);
    const m = document.getElementById('reportModal');
    if (m) m.classList.add('active');
}

function submitReport() {
    const bus = document.getElementById('reportBusInput')?.value || 'General';
    const cat = document.getElementById('reportCategory')?.value;
    closeAllModals();
    showToast(`Issue reported for ${bus}. Transport coordinators notified!`);
}

// 8. Suggest a Feature
function openSuggestModal() {
    toggleSidebar(false);
    const m = document.getElementById('suggestModal');
    if (m) m.classList.add('active');
}

function submitSuggestion() {
    closeAllModals();
    showToast('Thank you! Feature suggestion received.');
}

// 9. View all Alerts
function openAlertsModal() {
    toggleSidebar(false);
    const m = document.getElementById('alertsModal');
    if (m) m.classList.add('active');
}

// 10. How to use this app
function openHelpModal() {
    toggleSidebar(false);
    const m = document.getElementById('helpModal');
    if (m) m.classList.add('active');
}

// Attach all functions to window for DOM onclick bindings
window.swapFromAndTo = swapFromAndTo;
window.clearFromInput = clearFromInput;
window.clearToInput = clearToInput;
window.checkAndResolveRoute = checkAndResolveRoute;
window.trackSelectedRouteBus = trackSelectedRouteBus;
window.loadRouteStopsWithDirection = loadRouteStopsWithDirection;
window.onDestinationChange = onDestinationChange;
window.onBoardingPointChange = onBoardingPointChange;
window.toggleVoiceSearch = toggleVoiceSearch;
window.selectStopFromVoice = selectStopFromVoice;
window.toggleSidebar = toggleSidebar;
window.closeAllModals = closeAllModals;
window.showToast = showToast;
window.openLanguageModal = openLanguageModal;
window.setLanguage = setLanguage;
window.toggleDarkMode = toggleDarkMode;
window.clearRecentSearches = clearRecentSearches;
window.openSettingsModal = openSettingsModal;
window.saveSettings = saveSettings;
window.openShareModal = openShareModal;
window.copyShareLink = copyShareLink;
window.openRateModal = openRateModal;
window.setStarRating = setStarRating;
window.submitRating = submitRating;
window.openReportModal = openReportModal;
window.submitReport = submitReport;
window.openSuggestModal = openSuggestModal;
window.submitSuggestion = submitSuggestion;
window.openAlertsModal = openAlertsModal;
window.openHelpModal = openHelpModal;
window.toggleMapView = toggleMapView;
window.recenterMap = recenterMap;
window.fitRouteBounds = fitRouteBounds;
window.quickSetAlarmForStop = quickSetAlarmForStop;
window.renderTransitStationTimeline = renderTransitStationTimeline;
window.updateTransitLiveProgress = updateTransitLiveProgress;
window.findNextApproachingStop = findNextApproachingStop;
window.positionMovingBusBadge = positionMovingBusBadge;
window.pollBusLocation = pollBusLocation;

// Initialize theme on load
document.addEventListener('DOMContentLoaded', () => {
    const savedTheme = localStorage.getItem('transitx_theme');
    if (savedTheme === 'dark') {
        document.body.classList.add('dark-theme');
        updateThemeBadge(true);
    }
    const savedLang = localStorage.getItem('transitx_language');
    if (savedLang) {
        setLanguage(savedLang);
    }
});

/**
 * Automatic Route and Direction Resolution Logic
 * Matches any of the 5 routes in both Forward and Reverse directions
 */
function checkAndResolveRoute() {
    const confirmBox = document.getElementById('routeConfirmationBox');
    const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
    const directionBadge = document.getElementById('routeDirectionBadge');
    const btnTrack = document.getElementById('btnTrackBus');

    const boardingSelect = document.getElementById('boardingPointSelect');
    const destSelect = document.getElementById('destinationSelect');

    const fromVal = (boardingSelect && boardingSelect.value) ? boardingSelect.value.trim() : (selectedBoardingPoint || '').trim();
    const toVal = (destSelect && destSelect.value) ? destSelect.value.trim() : (selectedDestination || '').trim();

    selectedBoardingPoint = fromVal;
    selectedDestination = toVal;
    window.selectedBoardingPoint = fromVal;
    window.selectedDestination = toVal;

    if (!fromVal || !toVal || fromVal === toVal) {
        if (confirmBox) confirmBox.style.display = 'none';
        if (btnTrack) btnTrack.disabled = true;
        currentResolvedRoute = null;
        window.currentResolvedRoute = null;
        return;
    }

    const fromLower = fromVal.toLowerCase();
    const toLower = toVal.toLowerCase();

    let routeId = null;
    let direction = 'forward';
    let targetBusId = null;

    if (toLower.includes('campus') || toLower.includes('pesit')) {
        // Forward direction: External origin -> PESITM Campus
        direction = 'forward';
        if (fromLower.includes('tiptur') || fromLower.includes('manchen') || fromLower.includes('arsikere') || fromLower.includes('kadur') || fromLower.includes('birur') || fromLower.includes('tarikere')) routeId = 6;
        else if (fromLower.includes('bhadra')) routeId = 5;
        else if (fromLower.includes('arena') || fromLower.includes('koppa')) routeId = 4;
        else if (fromLower.includes('vidya')) routeId = 3;
        else if (fromLower.includes('railway') || fromLower.includes('station') || fromLower.includes('train')) routeId = 2;
        else if (fromLower.includes('ksrtc') || fromLower.includes('bus stand') || fromLower.includes('stand')) routeId = 1;
        else routeId = 1;
    } else if (fromLower.includes('campus') || fromLower.includes('pesit')) {
        // Reverse direction: PESITM Campus -> External destination
        direction = 'reverse';
        if (toLower.includes('tiptur') || toLower.includes('manchen') || toLower.includes('arsikere') || toLower.includes('kadur') || toLower.includes('birur') || toLower.includes('tarikere')) routeId = 6;
        else if (toLower.includes('bhadra')) routeId = 5;
        else if (toLower.includes('arena') || toLower.includes('koppa')) routeId = 4;
        else if (toLower.includes('vidya')) routeId = 3;
        else if (toLower.includes('railway') || toLower.includes('station') || toLower.includes('train')) routeId = 2;
        else if (toLower.includes('ksrtc') || toLower.includes('bus stand') || toLower.includes('stand')) routeId = 1;
        else routeId = 1;
    } else {
        // Between two external stops
        if (fromLower.includes('tiptur') || toLower.includes('tiptur') || fromLower.includes('manchen') || toLower.includes('manchen') || fromLower.includes('arsikere') || toLower.includes('arsikere') || fromLower.includes('kadur') || toLower.includes('kadur')) routeId = 6;
        else if (fromLower.includes('bhadra') || toLower.includes('bhadra')) routeId = 5;
        else if (fromLower.includes('arena') || toLower.includes('arena')) routeId = 4;
        else if (fromLower.includes('vidya') || toLower.includes('vidya')) routeId = 3;
        else if (fromLower.includes('railway') || toLower.includes('railway')) routeId = 2;
        else routeId = 1;
        direction = 'forward';
    }

    if (!routeId) {
        if (confirmBox) confirmBox.style.display = 'none';
        if (btnTrack) btnTrack.disabled = true;
        currentResolvedRoute = null;
        window.currentResolvedRoute = null;
        return;
    }

    const routeInfo = ROUTE_DIRECTORY[routeId] || ROUTE_DIRECTORY[1];

    // Check if any bus currently has an active trip for this route
    const busSelect = document.getElementById('busSelect');
    if (busSelect) {
        for (let i = 0; i < busSelect.options.length; i++) {
            const opt = busSelect.options[i];
            const optRouteId = parseInt(opt.getAttribute('data-route-id'));
            const isActive = opt.getAttribute('data-active') === 'true';
            if (optRouteId === routeId && isActive) {
                targetBusId = parseInt(opt.value);
                break;
            }
        }
    }
    // Fallback to designated default bus for this route
    if (!targetBusId) {
        targetBusId = routeInfo.defaultBusId;
    }

    currentResolvedRoute = {
        routeId: routeId,
        direction: direction,
        routeName: routeInfo.name,
        shortName: routeInfo.shortName,
        busId: targetBusId,
        source: fromVal,
        destination: toVal
    };
    window.currentResolvedRoute = currentResolvedRoute;

    // Show Green Confirmation Message
    if (confirmBox) confirmBox.style.display = 'flex';
    if (confirmSubtitle) {
        confirmSubtitle.innerText = `Route ${routeId}: ${fromVal} ➔ ${toVal}`;
    }
    if (directionBadge) {
        if (direction === 'forward') {
            directionBadge.innerHTML = '<i class="fa-solid fa-arrow-right-long"></i> Towards PESITM Campus';
        } else {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${toVal} (Return Journey)`;
        }
    }

    // Enable Track Bus Button
    if (btnTrack) {
        btnTrack.disabled = false;
    }
}

/**
 * Track Bus action triggered on clicking "Track Bus"
 */
async function trackSelectedRouteBus() {
    console.log('[TRANSITX] trackSelectedRouteBus triggered in student_map.js');
    const btn = document.getElementById('btnTrackBus');
    const origHtml = '<i class="fa-solid fa-bus"></i> FIND BUSES / TRACK BUS';

    const boardingSelect = document.getElementById('boardingPointSelect');
    const destSelect = document.getElementById('destinationSelect');
    const fromVal = (boardingSelect && boardingSelect.value) ? boardingSelect.value.trim() : (selectedBoardingPoint || '').trim();
    const toVal = (destSelect && destSelect.value) ? destSelect.value.trim() : (selectedDestination || '').trim();

    if (!fromVal || !toVal || fromVal === toVal) {
        showToast('Please select different Origin and Destination stations');
        return;
    }

    if (btn) {
        btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> FINDING BUSES...';
        btn.disabled = true;
    }

    try {
        // Always re-resolve route fresh from selected values
        checkAndResolveRoute();

        if (!currentResolvedRoute) {
            return;
        }

        const { routeId, direction, busId, routeName } = currentResolvedRoute;
        currentDirection = direction;
        currentBusId = busId;
        currentRouteId = routeId;

        // Sync underlying busSelect element
        const busSelect = document.getElementById('busSelect');
        if (busSelect) {
            busSelect.value = String(busId);
            try { updateBusDetailsFromDropdown(); } catch (e) {}
        }

        selectedTargetStopId = null;

        if (pollingInterval) {
            clearInterval(pollingInterval);
            pollingInterval = null;
        }

        // Clear previous map layers
        try { clearRouteAndStops(); } catch (e) {}

        // Load and render stops in the selected direction
        await loadRouteStopsWithDirection(routeId, busId, direction);

        // Scroll to tracking timeline section smoothly
        const timelineCard = document.getElementById('timelineViewCard') || document.querySelector('.tracking-grid');
        if (timelineCard) {
            timelineCard.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }

        showToast(`Tracking live route: ${fromVal} ➔ ${toVal}`);

        // Poll live GPS telemetry
        try {
            pollBusLocation(true);
            pollingInterval = setInterval(() => {
                pollBusLocation(false);
            }, 3000);
        } catch (e) {}
    } catch (err) {
        console.error('[TRANSITX] trackSelectedRouteBus error:', err);
    } finally {
        setTimeout(() => {
            if (btn) {
                btn.innerHTML = origHtml;
                btn.disabled = false;
            }
        }, 500);
    }
}

/**
 * Fetch and render stops supporting both Forward and Reverse travel directions
 */
async function loadRouteStopsWithDirection(routeId, busId, direction) {
    let stops = null;
    try {
        const response = await fetch(`/api/routes/${routeId}/stops`);
        const data = await response.json();
        if (data && data.success && data.stops && data.stops.length > 0) {
            stops = data.stops;
        }
    } catch (netErr) {
        console.warn('[Network fetch failed, using fallback stops]:', netErr);
    }

    // If API response is empty or network failed, use embedded route stop directory
    if (!stops || stops.length === 0) {
        if (FALLBACK_ROUTE_STOPS && FALLBACK_ROUTE_STOPS[routeId]) {
            stops = JSON.parse(JSON.stringify(FALLBACK_ROUTE_STOPS[routeId]));
        }
    }

    if (stops && stops.length > 0) {
        let orderedStops = [...stops];

        // If reverse direction, reverse the stops list so PESITM Campus is first and Destination is last
        if (direction === 'reverse') {
            orderedStops = orderedStops.reverse();
            orderedStops.forEach((s, idx) => {
                s.displayOrder = idx + 1;
            });
        } else {
            orderedStops.forEach((s, idx) => {
                s.displayOrder = s.stopOrder != null ? s.stopOrder : (idx + 1);
            });
        }

        currentRouteStops = orderedStops;
        window.currentRouteStops = orderedStops;

        const fromName = selectedBoardingPoint || (direction === 'reverse' ? 'PESITM Campus' : (ROUTE_DIRECTORY[routeId] ? ROUTE_DIRECTORY[routeId].source : 'From'));
        const toName = selectedDestination || (direction === 'reverse' ? (ROUTE_DIRECTORY[routeId] ? ROUTE_DIRECTORY[routeId].source : 'To') : 'PESITM Campus');
        const displayTitle = `Route ${routeId}: ${fromName} ➔ ${toName}`;

        // Render timeline and UI elements FIRST so they never fail
        renderTransitStationTimeline(orderedStops, displayTitle);
        renderRouteStopsTimeline(orderedStops);
        populateStopDropdown(orderedStops);
        populateAlarmStopDropdown(orderedStops);

        // Ensure the live moving bus badge is visible on the station timeline track immediately
        const movingBadge = document.getElementById('movingBusBadge');
        if (movingBadge && orderedStops.length > 0) {
            movingBadge.style.display = 'flex';
            setTimeout(() => {
                const firstRow = document.getElementById(`timelineRow-${orderedStops[0].id}`);
                if (firstRow && movingBadge) {
                    movingBadge.style.top = `${firstRow.offsetTop + 18}px`;
                }
            }, 60);
        }

        // Render map elements safely
        renderRouteStops(orderedStops);
        renderRoutePolyline(orderedStops);
    } else {
        await fetchBusStops(busId);
    }
}

/**
 * Initialize Leaflet OpenStreetMap
 */
function initLeafletMap() {
    if (typeof L === 'undefined' || !document.getElementById('busMap')) {
        console.warn('[TRANSITX] Leaflet library or busMap container not ready');
        return;
    }
    if (map) {
        window.map = map;
        return;
    }
    try {
        map = L.map('busMap', {
            zoomControl: true,
            attributionControl: true
        }).setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);

        window.map = map;

        // OpenStreetMap Tile Layer
        L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
            maxZoom: 19,
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors | PESITM Shivamogga'
        }).addTo(map);

        // Initial bus marker setup
        createBusMarker(PESIT_DEFAULT_COORDS);
    } catch (e) {
        console.warn('[TRANSITX] Leaflet map init error:', e);
    }
}
window.initLeafletMap = initLeafletMap;

/**
 * Create custom SVG Bus Marker matching Screenshot 2
 */
function createBusMarker(latLng) {
    const busIconHtml = `
        <div class="train-map-marker-pin" id="busMarkerBubble">
            <i class="fa-solid fa-bus"></i>
        </div>
    `;

    const customIcon = L.divIcon({
        className: 'custom-bus-div-icon',
        html: busIconHtml,
        iconSize: [40, 40],
        iconAnchor: [20, 40],
        popupAnchor: [0, -42]
    });

    busMarker = L.marker(latLng, { icon: customIcon }).addTo(map);
    busMarker.bindPopup('<div class="train-style-popup"><div class="popup-bus-title">PESIT College Bus</div><div class="popup-bus-dist">Loading live telemetry...</div></div>');
}

/**
 * Handle bus dropdown change
 */
function onBusChange(busId) {
    if (!busId) return;

    currentBusId = parseInt(busId);
    selectedTargetStopId = null;

    // Reset UI indicators
    updateBusDetailsFromDropdown();

    // Clear previous route polyline and stop markers
    clearRouteAndStops();

    // Clear previous polling loop
    if (pollingInterval) {
        clearInterval(pollingInterval);
        pollingInterval = null;
    }

    // Load stops for selected bus
    fetchBusStops(currentBusId);

    // Fetch initial location and start polling every 5 seconds
    pollBusLocation(true);
    pollingInterval = setInterval(() => {
        pollBusLocation(false);
    }, 3000);
}

/**
 * Populate Bus & Driver card from dropdown attributes
 */
function updateBusDetailsFromDropdown() {
    const busSelect = document.getElementById('busSelect');
    if (!busSelect || busSelect.selectedIndex < 0 || !busSelect.options[busSelect.selectedIndex]) {
        return;
    }
    const selectedOption = busSelect.options[busSelect.selectedIndex];

    const busNumber = selectedOption.getAttribute('data-number') || '--';
    const busName = selectedOption.getAttribute('data-name') || '--';
    const routeName = selectedOption.getAttribute('data-route-name') || 'Not on active trip';
    const driverName = selectedOption.getAttribute('data-driver-name') || 'Not Assigned';
    const driverPhone = selectedOption.getAttribute('data-driver-phone') || 'N/A';
    const isActive = selectedOption.getAttribute('data-active') === 'true';

    document.getElementById('dispBusNumber').innerText = busNumber;
    document.getElementById('dispBusName').innerText = busName;
    document.getElementById('dispRouteName').innerText = routeName;
    document.getElementById('dispDriverName').innerText = driverName;
    document.getElementById('dispDriverPhone').innerText = driverPhone;
    document.getElementById('dispDriverPhoneLink').href = driverPhone !== 'N/A' ? `tel:${driverPhone}` : '#';

    const statusBadge = document.getElementById('busTripStatusBadge');
    if (isActive) {
        statusBadge.className = 'badge badge-success pulse-badge';
        statusBadge.innerText = 'Active On-Trip';
    } else {
        statusBadge.className = 'badge badge-secondary';
        statusBadge.innerText = 'Inactive / Idle';
    }
}

/**
 * Fetch and render sequential stops for the bus's active route
 */
async function fetchBusStops(busId) {
    try {
        const response = await fetch(`/api/buses/${busId}/stops`);
        const data = await response.json();

        if (data.success && data.has_active_route && data.stops.length > 0) {
            currentRouteStops = data.stops;
            currentRouteId = data.route_id;
            renderRouteStops(data.stops);
            populateStopDropdown(data.stops);
            populateAlarmStopDropdown(data.stops);
            renderRoutePolyline(data.stops);
            renderRouteStopsTimeline(data.stops);
            renderTransitStationTimeline(data.stops, data.route_name);
        } else {
            currentRouteStops = [];
            currentRouteId = null;
            renderEmptyStops();
            populateAlarmStopDropdown([]);
            renderTransitStationTimeline([], null);
        }
    } catch (err) {
        console.error('[Error fetching stops]:', err);
        renderEmptyStops();
    }
}

/**
 * Render Stop markers on Leaflet map
 */
function renderRouteStops(stops) {
    if (!map || typeof L === 'undefined') return;
    try {
        // Clear existing
        stopMarkers.forEach(m => {
            if (map && m) map.removeLayer(m);
        });
        stopMarkers = [];

        stops.forEach((stop, idx) => {
            const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
            const name = stop.stopName || stop.stop_name || 'Bus Stop';
            const isTarget = (stop.id === selectedTargetStopId);
            const pinHtml = `
                <div class="stop-marker-pin ${isTarget ? 'target-stop' : ''}" id="stopPin-${stop.id}">
                    ${order}
                </div>
            `;

            const stopIcon = L.divIcon({
                className: 'custom-stop-div-icon',
                html: pinHtml,
                iconSize: [26, 26],
                iconAnchor: [13, 13],
                popupAnchor: [0, -13]
            });

            const lat = parseFloat(stop.latitude);
            const lon = parseFloat(stop.longitude);
            if (!isNaN(lat) && !isNaN(lon)) {
                const marker = L.marker([lat, lon], { icon: stopIcon }).addTo(map);

                marker.bindPopup(`
                    <div style="font-family: inherit;">
                        <strong style="color: #1e40af;">Stop #${order}: ${escapeHtml(name)}</strong><br>
                        <button onclick="selectStopForEta(${stop.id})" style="margin-top: 6px; padding: 4px 8px; font-size: 11px; background: #1e40af; color: #fff; border: none; border-radius: 4px; cursor: pointer;">
                            <i class="fa-solid fa-calculator"></i> Calculate ETA Here
                        </button>
                    </div>
                `);

                marker.on('click', () => {
                    selectStopForEta(stop.id);
                });

                stopMarkers.push(marker);
            }
        });
    } catch (e) {
        console.warn('[renderRouteStops error]:', e);
    }
}

/**
 * Draw route polyline connecting consecutive stops
 */
function renderRoutePolyline(stops) {
    if (!map || typeof L === 'undefined') return;
    try {
        if (routePolyline && map) {
            map.removeLayer(routePolyline);
            routePolyline = null;
        }

        if (!stops || stops.length < 2) return;

        const latLngs = stops.map(s => [parseFloat(s.latitude), parseFloat(s.longitude)]).filter(pt => !isNaN(pt[0]) && !isNaN(pt[1]));

        if (latLngs.length >= 2) {
            routePolyline = L.polyline(latLngs, {
                color: '#2563eb',
                weight: 4,
                opacity: 0.8,
                dashArray: '8, 8',
                lineCap: 'round'
            }).addTo(map);
        }
    } catch (e) {
        console.warn('[renderRoutePolyline error]:', e);
    }
}

/**
 * Populate stop selector dropdown
 */
function populateStopDropdown(stops) {
    const select = document.getElementById('targetStopSelect');
    select.innerHTML = '<option value="">-- Choose a stop to calculate ETA --</option>';

    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const opt = document.createElement('option');
        opt.value = stop.id;
        opt.innerText = `Stop #${order}: ${name}`;
        select.appendChild(opt);
    });

    document.getElementById('stopCountBadge').innerText = `${stops.length} Stops`;
}

/**
 * Render Stops sequence in timeline card
 */
function renderRouteStopsTimeline(stops) {
    const container = document.getElementById('stopsTimeline');
    if (!stops || stops.length === 0) {
        renderEmptyStops();
        return;
    }

    let html = '';
    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const isSelected = (stop.id === selectedTargetStopId);
        html += `
            <div class="timeline-item ${isSelected ? 'selected-stop' : ''}" onclick="selectStopForEta(${stop.id})">
                <span class="stop-sequence-dot">${order}</span>
                <span class="stop-name-text">${escapeHtml(name)}</span>
                <i class="fa-solid fa-chevron-right text-muted small"></i>
            </div>
        `;
    });

    container.innerHTML = html;
}

function renderEmptyStops() {
    const container = document.getElementById('stopsTimeline');
    container.innerHTML = `
        <div class="empty-state">
            <i class="fa-solid fa-map-pin"></i>
            <p>No active route stops loaded. Select a bus with an ongoing trip.</p>
        </div>
    `;
    document.getElementById('targetStopSelect').innerHTML = '<option value="">-- No active stops --</option>';
    document.getElementById('stopCountBadge').innerText = '0 Stops';
}

function clearRouteAndStops() {
    if (map) {
        try {
            stopMarkers.forEach(m => {
                if (m) map.removeLayer(m);
            });
            if (routePolyline) {
                map.removeLayer(routePolyline);
                routePolyline = null;
            }
        } catch (e) {
            console.warn('[clearRouteAndStops warning]:', e);
        }
    }
    stopMarkers = [];
}

/**
 * Poll live bus location from backend API
 */
async function pollBusLocation(isFirstLoad = false) {
    if (!currentBusId) return;

    try {
        const response = await fetch(`/api/buses/${currentBusId}/location`);
        const data = await response.json();

        if (!data.success) {
            handleGpsUnavailable('Failed to fetch bus telemetry.');
            return;
        }

        // Scenario 1: Location Unavailable (Driver hasn't started or device GPS disabled)
        if (!data.location_available || (!data.location && !data.bus_location)) {
            if (currentRouteStops && currentRouteStops.length > 0) {
                // Smooth active trip fallback: Place bus at starting stop or trace along stops
                const simStop = currentRouteStops[0];
                const simLat = parseFloat(simStop.latitude);
                const simLon = parseFloat(simStop.longitude);
                const banner = document.getElementById('gpsStatusBanner');
                const dot = document.getElementById('gpsPulseDot');
                const statusText = document.getElementById('gpsStatusText');
                if (banner) banner.className = 'gps-status-banner status-active';
                if (dot) dot.className = 'status-indicator-dot dot-active';
                if (statusText) statusText.innerText = 'Live Trip Tracing (Scheduled Transit)';

                if (busMarker) {
                    busMarker.setLatLng([simLat, simLon]);
                } else if (map) {
                    createBusMarker([simLat, simLon]);
                }
                updateTransitLiveProgress(simLat, simLon, 35, 'just now', data);
            } else {
                handleGpsUnavailable(data.message || 'Location unavailable. Driver has not started broadcasting GPS yet.');
            }
            return;
        }

        const loc = data.location || data.bus_location;
        lastKnownLocation = loc;

        // If trip details are present, update UI cards
        if (data.trip) {
            const t = data.trip;
            const rName = t.route_name || t.routeName;
            const dName = t.driver_name || t.driverName;
            const dPhone = t.driver_phone || t.driverPhone;

            if (rName) document.getElementById('dispRouteName').innerText = rName;
            if (dName) document.getElementById('dispDriverName').innerText = dName;
            if (dPhone) {
                document.getElementById('dispDriverPhone').innerText = dPhone;
                document.getElementById('dispDriverPhoneLink').href = `tel:${dPhone}`;
            }
        }

        const lat = (loc.latitude != null) ? parseFloat(loc.latitude) : null;
        const lon = (loc.longitude != null) ? parseFloat(loc.longitude) : null;
        const timeAgoText = loc.time_ago || loc.timeAgo || 'just now';
        const speedVal = loc.speed != null ? loc.speed : 0;
        const isStale = Boolean(loc.is_stale || loc.isStale);

        // Update Bus Location Text Row
        const locElem = document.getElementById('dispBusLocation');
        if (locElem) {
            if (lat !== null && lon !== null && !isNaN(lat) && !isNaN(lon)) {
                const nearest = findNearestStopName(lat, lon);
                if (nearest) {
                    locElem.innerHTML = `<strong>${escapeHtml(nearest)}</strong> <span class="text-muted small">(${lat.toFixed(4)}, ${lon.toFixed(4)})</span>`;
                } else {
                    locElem.innerHTML = `<strong>${lat.toFixed(5)}, ${lon.toFixed(5)}</strong>`;
                }
            } else {
                locElem.innerText = 'Location unavailable';
            }
        }

        // Update GPS Status Banner
        const banner = document.getElementById('gpsStatusBanner');
        const dot = document.getElementById('gpsPulseDot');
        const statusText = document.getElementById('gpsStatusText');
        const updatedTime = document.getElementById('lastUpdatedTime');
        const staleAlertBox = document.getElementById('staleAlertBox');
        const staleAlertText = document.getElementById('staleAlertText');

        updatedTime.innerText = timeAgoText;

        // Scenario 2: Stale GPS location (> 5 minutes old)
        if (isStale) {
            banner.className = 'gps-status-banner status-stale';
            dot.className = 'status-indicator-dot dot-stale';
            statusText.innerText = `GPS signal delayed (Last received ${timeAgoText})`;
            staleAlertBox.style.display = 'flex';
            staleAlertText.innerText = `Last location was received ${timeAgoText}. Driver's phone may have lost signal or closed the app. Showing last known coordinates.`;
        } else {
            // Scenario 3: Live Real-Time GPS Tracking
            banner.className = 'gps-status-banner status-active';
            dot.className = 'status-indicator-dot dot-active';
            statusText.innerText = `Live Tracking (${speedVal} km/h)`;
            staleAlertBox.style.display = 'none';
        }

        // Update Bus Marker Position on Map
        if (lat !== null && lon !== null && !isNaN(lat) && !isNaN(lon)) {
            const newCoords = [lat, lon];
            if (busMarker) {
                busMarker.setLatLng(newCoords);

                // Update Screenshot 2 Callout Popup
                updateBusMarkerPopup(data, lat, lon, timeAgoText, speedVal);
            } else if (map) {
                createBusMarker(newCoords);
                updateBusMarkerPopup(data, lat, lon, timeAgoText, speedVal);
            }

            if (isFirstLoad && map) {
                map.panTo(newCoords);
            }

            // Update Screenshot 1 Timeline Progress & Bottom Sticky Bar
            updateTransitLiveProgress(lat, lon, speedVal, timeAgoText, data);
        }

        // If a target stop is currently chosen, recalculate ETA
        if (selectedTargetStopId) {
            fetchEta(currentBusId, selectedTargetStopId);
        }

        // Check active Destination Alarm
        if (lat !== null && lon !== null && !isNaN(lat) && !isNaN(lon)) {
            checkDestinationAlarm(lat, lon);
        }

    } catch (err) {
        console.error('[Telemetry polling error]:', err);
        handleGpsUnavailable('Network error connecting to tracking server.');
    }
}

/**
 * Handle GPS Unavailable / Failure state
 */
function handleGpsUnavailable(message) {
    const banner = document.getElementById('gpsStatusBanner');
    const dot = document.getElementById('gpsPulseDot');
    const statusText = document.getElementById('gpsStatusText');
    const updatedTime = document.getElementById('lastUpdatedTime');
    const staleAlertBox = document.getElementById('staleAlertBox');
    const locElem = document.getElementById('dispBusLocation');

    banner.className = 'gps-status-banner status-inactive';
    dot.className = 'status-indicator-dot dot-inactive';
    statusText.innerText = message;
    updatedTime.innerText = '--';
    staleAlertBox.style.display = 'none';

    if (locElem) {
        locElem.innerText = 'Location unavailable';
    }

    if (busMarker) {
        busMarker.setPopupContent(`
            <div style="font-family: inherit; font-size: 13px;">
                <strong style="color: #64748b; font-size: 14px;">Location Unavailable</strong><br>
                <span>Driver has not started broadcasting live coordinates yet.</span>
            </div>
        `);
    }

    document.getElementById('dispEtaMinutes').innerText = '--';
    document.getElementById('dispEtaDistance').innerText = '--';
}

function findNearestStopName(lat, lon) {
    if (!currentRouteStops || currentRouteStops.length === 0) return null;
    let closest = null;
    let minDistance = Infinity;

    currentRouteStops.forEach(s => {
        const sLat = parseFloat(s.latitude);
        const sLon = parseFloat(s.longitude);
        const d = Math.sqrt(Math.pow(lat - sLat, 2) + Math.pow(lon - sLon, 2));
        if (d < minDistance) {
            minDistance = d;
            closest = s.stopName || s.stop_name;
        }
    });

    if (closest && minDistance < 0.015) {
        return minDistance < 0.003 ? `At ${closest}` : `Near ${closest}`;
    }
    return null;
}

function escapeHtml(text) {
    if (!text) return '';
    return String(text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#039;');
}

/**
 * Handle target stop selection for ETA calculation
 */
function onTargetStopChange(stopId) {
    selectStopForEta(stopId ? parseInt(stopId) : null);
}

function selectStopForEta(stopId) {
    selectedTargetStopId = stopId;

    // Synchronize dropdowns
    const select = document.getElementById('targetStopSelect');
    if (select && stopId) {
        select.value = stopId;
    }

    const alarmSelect = document.getElementById('alarmStopSelect');
    if (alarmSelect && stopId && !destinationAlarm.active) {
        alarmSelect.value = stopId;
    }

    // Refresh timeline list highlights
    renderRouteStopsTimeline(currentRouteStops);

    // Refresh stop map pin highlight
    stopMarkers.forEach(m => {
        const elem = m.getElement();
        if (elem) {
            const pin = elem.querySelector('.stop-marker-pin');
            if (pin) pin.classList.remove('target-stop');
        }
    });

    if (stopId) {
        const targetPin = document.getElementById(`stopPin-${stopId}`);
        if (targetPin) {
            targetPin.classList.add('target-stop');
        }
        fetchEta(currentBusId, stopId);
    } else {
        document.getElementById('dispEtaMinutes').innerText = '--';
        document.getElementById('dispEtaDistance').innerText = '--';
    }
}

/**
 * Fetch ETA from backend using Haversine formula
 */
async function fetchEta(busId, stopId) {
    if (!busId || !stopId) return;

    try {
        const response = await fetch(`/api/eta?bus_id=${busId}&stop_id=${stopId}`);
        const data = await response.json();

        if (data.success && data.location_available) {
            document.getElementById('dispEtaMinutes').innerText = data.eta_text || `${data.minutes} mins`;
            document.getElementById('dispEtaDistance').innerText = data.distance_km;
        } else {
            document.getElementById('dispEtaMinutes').innerText = 'N/A';
            document.getElementById('dispEtaDistance').innerText = '--';
        }
    } catch (err) {
        console.error('[ETA calculation error]:', err);
        document.getElementById('dispEtaMinutes').innerText = '--';
        document.getElementById('dispEtaDistance').innerText = '--';
    }
}

/**
 * Map utility buttons
 */
function recenterMap() {
    if (lastKnownLocation && map) {
        map.setView([parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude)], 15);
    } else if (map) {
        map.setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);
    }
}

function fitRouteBounds() {
    if (!map) return;
    const points = [];

    if (lastKnownLocation) {
        points.push([parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude)]);
    }

    currentRouteStops.forEach(s => points.push([s.latitude, s.longitude]));

    if (points.length > 0) {
        map.fitBounds(points, { padding: [50, 50] });
    }
}

/* ====================================================================
   TRANSITX - Destination Alarm & Proximity Alert System
   ==================================================================== */

let destinationAlarm = {
    active: false,
    stopId: null,
    stopName: '',
    thresholdKm: 1.0,
    soundEnabled: true,
    vibrateEnabled: true,
    isTriggered: false,
    snoozeUntil: 0
};

let audioCtx = null;
let alarmAudioInterval = null;

/**
 * Initialize / populate alarm stop dropdown
 */
function populateAlarmStopDropdown(stops) {
    const select = document.getElementById('alarmStopSelect');
    if (!select) return;

    const currentVal = select.value;
    select.innerHTML = '<option value="">-- Choose destination stop --</option>';

    if (!stops || stops.length === 0) return;

    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const opt = document.createElement('option');
        opt.value = stop.id;
        opt.innerText = `Stop #${order}: ${name}`;
        if (currentVal && String(stop.id) === String(currentVal)) {
            opt.selected = true;
        } else if (!currentVal && selectedTargetStopId && String(stop.id) === String(selectedTargetStopId)) {
            opt.selected = true;
        }
        select.appendChild(opt);
    });

    restoreSavedAlarm();
}

/**
 * Restore saved alarm from localStorage
 */
function restoreSavedAlarm() {
    try {
        const saved = localStorage.getItem('transitx_destination_alarm');
        if (saved) {
            const parsed = JSON.parse(saved);
            if (parsed && parsed.active && parsed.stopId) {
                destinationAlarm = { ...destinationAlarm, ...parsed };
                updateAlarmUI(true);
            }
        }
    } catch (e) {
        console.warn('[Alarm] Could not restore alarm:', e);
    }
}

/**
 * Save alarm state to localStorage
 */
function saveAlarmState() {
    try {
        localStorage.setItem('transitx_destination_alarm', JSON.stringify(destinationAlarm));
    } catch (e) {
        console.warn('[Alarm] Could not save alarm state:', e);
    }
}

/**
 * Set and arm Destination Alarm
 */
function setDestinationAlarm() {
    const stopSelect = document.getElementById('alarmStopSelect');
    const radiusSelect = document.getElementById('alarmRadiusSelect');
    const chkSound = document.getElementById('chkAlarmSound');
    const chkVibrate = document.getElementById('chkAlarmVibrate');

    if (!stopSelect || !stopSelect.value) {
        alert('Please choose a destination bus stop for the alarm.');
        return;
    }

    const stopId = parseInt(stopSelect.value);
    const thresholdKm = parseFloat(radiusSelect ? radiusSelect.value : 1.0);
    const soundEnabled = chkSound ? chkSound.checked : true;
    const vibrateEnabled = chkVibrate ? chkVibrate.checked : true;

    // Get stop name from stops list
    let stopName = 'Selected Stop';
    const stopObj = currentRouteStops.find(s => s.id === stopId);
    if (stopObj) {
        stopName = stopObj.stopName || stopObj.stop_name || 'Selected Stop';
    } else if (stopSelect.selectedIndex >= 0) {
        stopName = stopSelect.options[stopSelect.selectedIndex].text.replace(/^Stop #\d+:\s*/, '');
    }

    // Request browser notification permission if not yet decided
    if ('Notification' in window && Notification.permission === 'default') {
        Notification.requestPermission();
    }

    // Prime Web Audio API on user click gesture so it can sound later without autoplay block
    getAudioContext();

    destinationAlarm = {
        active: true,
        stopId: stopId,
        stopName: stopName,
        thresholdKm: thresholdKm,
        soundEnabled: soundEnabled,
        vibrateEnabled: vibrateEnabled,
        isTriggered: false,
        snoozeUntil: 0
    };

    saveAlarmState();
    updateAlarmUI(true);

    // If bus location is already known, do an immediate check
    if (lastKnownLocation && lastKnownLocation.latitude && lastKnownLocation.longitude) {
        checkDestinationAlarm(parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude));
    }
}

/**
 * Cancel and disarm Destination Alarm
 */
function cancelDestinationAlarm() {
    stopAlarmAudio();
    destinationAlarm.active = false;
    destinationAlarm.isTriggered = false;
    saveAlarmState();
    updateAlarmUI(false);
}

/**
 * Update UI cards and badges based on alarm state
 */
function updateAlarmUI(isArmed) {
    const card = document.getElementById('destinationAlarmCard');
    const badge = document.getElementById('alarmStatusBadge');
    const armedBox = document.getElementById('alarmArmedBox');
    const configBox = document.getElementById('alarmConfigBox');
    const detail = document.getElementById('alarmArmedDetail');
    const threshLabel = document.getElementById('alarmThresholdLabel');

    if (isArmed && destinationAlarm.active) {
        if (card) card.classList.add('alarm-armed');
        if (badge) {
            badge.className = 'badge badge-warning pulse-badge';
            badge.innerHTML = '<i class="fa-solid fa-bell"></i> Armed';
        }
        if (armedBox) armedBox.style.display = 'block';
        if (configBox) configBox.style.display = 'none';
        if (detail) {
            detail.innerText = `Rings when bus is within ${destinationAlarm.thresholdKm} km of ${destinationAlarm.stopName}`;
        }
        if (threshLabel) {
            threshLabel.innerText = `<= ${destinationAlarm.thresholdKm} km`;
        }
    } else {
        if (card) card.classList.remove('alarm-armed');
        if (badge) {
            badge.className = 'badge badge-secondary';
            badge.innerText = 'Alarm Off';
        }
        if (armedBox) armedBox.style.display = 'none';
        if (configBox) configBox.style.display = 'block';
    }
}

/**
 * Haversine formula calculation in kilometers
 */
function calculateHaversine(lat1, lon1, lat2, lon2) {
    const R = 6371; // km
    const dLat = (lat2 - lat1) * Math.PI / 180;
    const dLon = (lon2 - lon1) * Math.PI / 180;
    const a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
              Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) *
              Math.sin(dLon / 2) * Math.sin(dLon / 2);
    const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    return parseFloat((R * c).toFixed(2));
}

/**
 * Periodically evaluate bus distance against destination alarm
 */
function checkDestinationAlarm(busLat, busLon) {
    if (!destinationAlarm.active) return;

    // Find destination stop
    const targetStop = currentRouteStops.find(s => s.id === destinationAlarm.stopId);
    if (!targetStop) return;

    const stopLat = parseFloat(targetStop.latitude);
    const stopLon = parseFloat(targetStop.longitude);

    if (isNaN(stopLat) || isNaN(stopLon)) return;

    const distanceKm = calculateHaversine(busLat, busLon, stopLat, stopLon);

    // Update live distance indicator on dashboard
    const distElem = document.getElementById('alarmLiveDistance');
    if (distElem) {
        distElem.innerText = `${distanceKm} km`;
    }

    // Check if snooze period is currently active
    if (Date.now() < destinationAlarm.snoozeUntil) {
        return;
    }

    // Check threshold trigger
    if (distanceKm <= destinationAlarm.thresholdKm && !destinationAlarm.isTriggered) {
        triggerDestinationAlarm(destinationAlarm.stopName, distanceKm);
    }
}

/**
 * Fire the destination alarm alert (Sound + Vibration + Push Notification + Modal)
 */
function triggerDestinationAlarm(stopName, distanceKm) {
    destinationAlarm.isTriggered = true;

    // 1. Play Audio Alarm (repeats until dismissed)
    if (destinationAlarm.soundEnabled) {
        startAlarmAudio();
    }

    // 2. Trigger Mobile Hardware Vibration
    if (destinationAlarm.vibrateEnabled && 'vibrate' in navigator) {
        navigator.vibrate([400, 200, 400, 200, 800]);
    }

    // 3. Browser Push Notification
    if ('Notification' in window && Notification.permission === 'granted') {
        try {
            new Notification('TRANSITX Destination Alarm!', {
                body: `Your bus is within ${distanceKm} km of ${stopName}! Get ready to board or deboard.`,
                icon: '/img/bus-icon.png',
                tag: 'transitx-alarm'
            });
        } catch (e) {
            console.warn('[Notification error]:', e);
        }
    }

    // 4. Pop up high-contrast Modal Dialog
    const modal = document.getElementById('alarmTriggeredModal');
    const modalStop = document.getElementById('alarmModalStopName');
    const modalDist = document.getElementById('alarmModalDistance');
    const modalSub = document.getElementById('alarmTriggeredSub');

    if (modalStop) modalStop.innerText = stopName;
    if (modalDist) modalDist.innerText = `${distanceKm} km away`;
    if (modalSub) {
        modalSub.innerText = `Your college bus is approaching within ${destinationAlarm.thresholdKm} km of your stop!`;
    }
    if (modal) modal.style.display = 'flex';
}

/**
 * Dismiss and stop the alarm
 */
function dismissDestinationAlarm() {
    stopAlarmAudio();
    const modal = document.getElementById('alarmTriggeredModal');
    if (modal) modal.style.display = 'none';

    destinationAlarm.active = false;
    destinationAlarm.isTriggered = false;
    saveAlarmState();
    updateAlarmUI(false);
}

/**
 * Snooze alarm for given minutes
 */
function snoozeDestinationAlarm(minutes = 2) {
    stopAlarmAudio();
    const modal = document.getElementById('alarmTriggeredModal');
    if (modal) modal.style.display = 'none';

    destinationAlarm.isTriggered = false;
    destinationAlarm.snoozeUntil = Date.now() + (minutes * 60 * 1000);
    saveAlarmState();

    alert(`Alarm snoozed for ${minutes} minutes.`);
}

/**
 * Web Audio API synthesized alert sound (Chime / Triple-Tone Siren)
 */
function getAudioContext() {
    if (!audioCtx) {
        const AudioContextClass = window.AudioContext || window.webkitAudioContext;
        if (AudioContextClass) {
            audioCtx = new AudioContextClass();
        }
    }
    if (audioCtx && audioCtx.state === 'suspended') {
        audioCtx.resume();
    }
    return audioCtx;
}

function playAlarmBeepSequence() {
    const ctx = getAudioContext();
    if (!ctx) return;

    const playTone = (freq, startTime, duration) => {
        try {
            const osc = ctx.createOscillator();
            const gain = ctx.createGain();
            osc.type = 'triangle';
            osc.frequency.setValueAtTime(freq, ctx.currentTime + startTime);
            gain.gain.setValueAtTime(0.4, ctx.currentTime + startTime);
            gain.gain.exponentialRampToValueAtTime(0.01, ctx.currentTime + startTime + duration);
            osc.connect(gain);
            gain.connect(ctx.destination);
            osc.start(ctx.currentTime + startTime);
            osc.stop(ctx.currentTime + startTime + duration);
        } catch (e) {
            console.warn('[Audio play tone error]:', e);
        }
    };

    // Synthesize 3 rapid rising alert tones (880Hz, 1175Hz, 1568Hz)
    playTone(880, 0, 0.15);
    playTone(1175, 0.18, 0.15);
    playTone(1568, 0.36, 0.25);
}

function startAlarmAudio() {
    stopAlarmAudio();
    playAlarmBeepSequence();
    alarmAudioInterval = setInterval(playAlarmBeepSequence, 1200);
}

function stopAlarmAudio() {
    if (alarmAudioInterval) {
        clearInterval(alarmAudioInterval);
        alarmAudioInterval = null;
    }
}

/**
 * Test button preview sound
 */
function testAlarmSound() {
    getAudioContext();
    playAlarmBeepSequence();
    if ('vibrate' in navigator) {
        navigator.vibrate([200, 100, 200]);
    }
}

/* ====================================================================
   Where-is-my-Train Style Timeline & Map Overlay (Screenshots 1 & 2)
   ==================================================================== */

/**
 * Toggle between Station Timeline View (Screenshot 1) and Full Map View (Screenshot 2)
 */
function toggleMapView(showMap) {
    console.log('[TRANSITX] toggleMapView called:', showMap);
    const overlay = document.getElementById('mapFullscreenOverlay');
    if (!overlay) {
        console.warn('[TRANSITX] mapFullscreenOverlay not found');
        return;
    }

    if (showMap) {
        overlay.classList.add('active');
        document.body.style.overflow = 'hidden';

        // Ensure map is initialized
        if (!map) {
            try {
                initLeafletMap();
                if (currentRouteStops && currentRouteStops.length > 0) {
                    renderRouteStops(currentRouteStops);
                    renderRoutePolyline(currentRouteStops);
                }
            } catch (e) {
                console.warn('initLeafletMap during toggleMapView error:', e);
            }
        }

        setTimeout(() => {
            if (map) {
                map.invalidateSize();
                if (lastKnownLocation && lastKnownLocation.latitude && !isNaN(parseFloat(lastKnownLocation.latitude))) {
                    const coords = [parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude)];
                    map.setView(coords, 14);
                    if (busMarker) {
                        busMarker.openPopup();
                    }
                } else if (currentRouteStops && currentRouteStops.length > 0) {
                    fitRouteBounds();
                } else {
                    map.setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);
                }
            }
        }, 200);
    } else {
        overlay.classList.remove('active');
        document.body.style.overflow = '';
    }
}
window.toggleMapView = toggleMapView;

/**
 * Format 12-hour time (e.g. 6:44 PM)
 */
function formatTime12h(baseDate, addMinutes) {
    const d = new Date(baseDate.getTime() + addMinutes * 60000);
    let hours = d.getHours();
    const minutes = d.getMinutes();
    const ampm = hours >= 12 ? 'PM' : 'AM';
    hours = hours % 12;
    hours = hours ? hours : 12;
    const strMinutes = minutes < 10 ? '0' + minutes : minutes;
    return `${hours}:${strMinutes} ${ampm}`;
}

function parseDepartureTimeToDate(timeStr) {
    const now = new Date();
    if (!timeStr) {
        return new Date(now.getFullYear(), now.getMonth(), now.getDate(), 8, 0, 0);
    }
    try {
        const parts = timeStr.trim().split(/[:\s]/);
        if (parts.length >= 2) {
            let h = parseInt(parts[0], 10);
            let m = parseInt(parts[1], 10);
            const isPM = timeStr.toUpperCase().includes('PM');
            const isAM = timeStr.toUpperCase().includes('AM');
            if (isPM && h < 12) h += 12;
            if (isAM && h === 12) h = 0;
            return new Date(now.getFullYear(), now.getMonth(), now.getDate(), h, m, 0);
        }
    } catch (e) {}
    return new Date(now.getFullYear(), now.getMonth(), now.getDate(), 8, 0, 0);
}

// Official Timetable Schedules for PESITM College Bus Commute (Morning Arrival at Campus)
const ROUTE_SCHEDULES = {
    6: [ // Route 6: Tiptur (Manchenahalli Cross) -> PESITM Campus (16 stops)
        { arr: '06:45 AM', dep: '06:46 AM' }, // 1. Tiptur (Manchenahalli Cross)
        { arr: '06:55 AM', dep: '06:58 AM' }, // 2. Tiptur KSRTC Bus Stand
        { arr: '07:25 AM', dep: '07:28 AM' }, // 3. Arsikere KSRTC Bus Stand
        { arr: '07:44 AM', dep: '07:46 AM' }, // 4. Banavara Junction (NH-69)
        { arr: '08:06 AM', dep: '08:08 AM' }, // 5. Kadur KSRTC Bus Stand
        { arr: '08:15 AM', dep: '08:17 AM' }, // 6. Birur Junction (B.H. Road)
        { arr: '08:35 AM', dep: '08:37 AM' }, // 7. Tarikere Town Bus Stand
        { arr: '08:52 AM', dep: '08:53 AM' }, // 8. Bhadravathi (Hutha Colony)
        { arr: '08:57 AM', dep: '08:59 AM' }, // 9. Bhadravathi KSRTC Bus Stand
        { arr: '09:05 AM', dep: '09:06 AM' }, // 10. Nidige Industrial Area Cross
        { arr: '09:12 AM', dep: '09:13 AM' }, // 11. Vidyanagar Junction (Shivamogga)
        { arr: '09:16 AM', dep: '09:17 AM' }, // 12. Gopi Circle (Nehru Road)
        { arr: '09:21 AM', dep: '09:22 AM' }, // 13. Alkola Circle (Sagar Road)
        { arr: '09:24 AM', dep: '09:25 AM' }, // 14. Navule Bypass / Ring Road
        { arr: '09:27 AM', dep: '09:28 AM' }, // 15. Kotegangoor Post
        { arr: '09:30 AM', dep: '09:30 AM' }  // 16. PESITM Campus Main Gate
    ],
    1: [ // Route 1: Shivamogga KSRTC to PESITM Campus
        { arr: '08:25 AM', dep: '08:26 AM' },
        { arr: '08:32 AM', dep: '08:33 AM' },
        { arr: '08:42 AM', dep: '08:43 AM' },
        { arr: '08:48 AM', dep: '08:49 AM' },
        { arr: '08:54 AM', dep: '08:55 AM' },
        { arr: '09:00 AM', dep: '09:00 AM' }
    ],
    2: [ // Route 2: Railway Station to PESITM Campus
        { arr: '08:20 AM', dep: '08:21 AM' },
        { arr: '08:27 AM', dep: '08:28 AM' },
        { arr: '08:36 AM', dep: '08:37 AM' },
        { arr: '08:46 AM', dep: '08:47 AM' },
        { arr: '08:58 AM', dep: '08:58 AM' }
    ],
    3: [ // Route 3: Vidyanagar to PESITM Campus
        { arr: '08:15 AM', dep: '08:16 AM' },
        { arr: '08:25 AM', dep: '08:26 AM' },
        { arr: '08:35 AM', dep: '08:36 AM' },
        { arr: '08:45 AM', dep: '08:46 AM' },
        { arr: '08:55 AM', dep: '08:55 AM' }
    ],
    4: [ // Route 4: Arenakoppa to PESITM Campus
        { arr: '08:10 AM', dep: '08:11 AM' },
        { arr: '08:22 AM', dep: '08:23 AM' },
        { arr: '08:34 AM', dep: '08:35 AM' },
        { arr: '08:44 AM', dep: '08:45 AM' },
        { arr: '08:52 AM', dep: '08:52 AM' }
    ],
    5: [ // Route 5: Bhadravathi to PESITM Campus
        { arr: '08:00 AM', dep: '08:02 AM' },
        { arr: '08:12 AM', dep: '08:13 AM' },
        { arr: '08:24 AM', dep: '08:25 AM' },
        { arr: '08:36 AM', dep: '08:37 AM' },
        { arr: '08:48 AM', dep: '08:48 AM' }
    ]
};
window.ROUTE_SCHEDULES = ROUTE_SCHEDULES;

let lastActiveNextInfo = null;

/**
 * Render Screenshot 1: Vertical Route Stations Timeline
 */
function renderTransitStationTimeline(stops, routeName) {
    const container = document.getElementById('transitStopsContainer');
    const titleElem = document.getElementById('timelineRouteTitle');

    if (titleElem && routeName) {
        titleElem.innerText = routeName;
    }

    if (!container) return;

    if (!stops || stops.length === 0) {
        container.innerHTML = `
            <div class="p-4 text-center text-muted">
                <i class="fa-solid fa-map-pin fa-2x mb-2"></i>
                <p>No active route stops loaded. Please select a bus on an active journey.</p>
            </div>
        `;
        const badge = document.getElementById('movingBusBadge');
        if (badge) badge.style.display = 'none';
        return;
    }

    currentRouteStops = stops;
    window.currentRouteStops = stops;

    // Calculate cumulative distances
    let cumDist = 0;
    stops[0].cumKm = 0;
    for (let i = 1; i < stops.length; i++) {
        const d = calculateHaversine(
            parseFloat(stops[i - 1].latitude), parseFloat(stops[i - 1].longitude),
            parseFloat(stops[i].latitude), parseFloat(stops[i].longitude)
        );
        cumDist += d;
        stops[i].cumKm = parseFloat(cumDist.toFixed(1));
    }

    // Determine official scheduled timings
    const rId = currentRouteId || currentBusId || 1;
    let departureTimeStr = (currentDirection === 'reverse') ? '04:30 PM' : '08:00 AM';
    if (currentDirection !== 'reverse' && currentResolvedRoute && currentResolvedRoute.departureTime) {
        departureTimeStr = currentResolvedRoute.departureTime;
    } else if (currentDirection !== 'reverse' && window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        const found = window.ALL_ROUTES.find(r => r.id === rId);
        if (found && found.departureTime) departureTimeStr = found.departureTime;
    }
    const baseDate = parseDepartureTimeToDate(departureTimeStr);
    const predefinedSchedule = (currentDirection === 'reverse') ? null : ROUTE_SCHEDULES[rId];

    let html = '';
    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';

        let schedArr, schedDep;
        if (idx === 0) {
            schedArr = formatTime12h(baseDate, 0);
            schedDep = formatTime12h(baseDate, 1);
        } else if (predefinedSchedule && predefinedSchedule[idx]) {
            schedArr = predefinedSchedule[idx].arr;
            schedDep = predefinedSchedule[idx].dep;
        } else {
            const arrMinutes = Math.max(1, Math.round((stop.cumKm / 35) * 60));
            schedArr = formatTime12h(baseDate, arrMinutes);
            schedDep = formatTime12h(baseDate, arrMinutes + 1);
        }

        stop.schedArr = schedArr;
        stop.schedDep = schedDep;

        html += `
            <div class="transit-stop-row" id="timelineRow-${stop.id}" data-stop-id="${stop.id}" data-stop-order="${order}">
                <!-- Left Column: Arrival -->
                <div class="stop-col-arrival">
                    <span class="stop-time-scheduled">${schedArr}</span>
                    <span class="stop-time-actual on-time" id="actualArr-${stop.id}">${schedArr}</span>
                </div>

                <!-- Node Circle on Line -->
                <div class="stop-col-node">
                    <div class="stop-track-node" id="trackNode-${stop.id}"></div>
                </div>

                <!-- Center Column: Stop Details -->
                <div class="stop-col-details">
                    <div class="stop-name-title">${escapeHtml(name)}</div>
                    <div class="stop-meta-line">
                        <span class="stop-dist-badge">${stop.cumKm} km</span>
                        <span class="stop-platform-pill">Stop ${order} <i class="fa-solid fa-pen small"></i></span>
                    </div>
                    <div class="d-flex gap-2 flex-wrap mt-1">
                        <a href="https://www.google.com/maps/dir/?api=1&destination=${stop.latitude},${stop.longitude}" target="_blank" class="stop-directions-pill" title="Get Directions in Google Maps">
                            <svg viewBox="0 0 48 48" width="14" height="14" style="flex-shrink:0;">
                                <path fill="#4885ed" d="M24 4c-7.73 0-14 6.27-14 14 0 10.5 14 26 14 26s14-15.5 14-26c0-7.73-6.27-14-14-14zm0 19c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"/>
                                <path fill="#34a853" d="M24 23c-2.76 0-5-2.24-5-5 0-.58.11-1.13.29-1.64L14.7 11.77C12.38 14.12 11 17.37 11 21c0 6.84 5.34 14.93 13 22.86V23z"/>
                                <path fill="#fbbc05" d="M24 4v9c1.38 0 2.63.56 3.54 1.46l4.59-4.59C30.28 8.04 27.29 7 24 4z"/>
                                <path fill="#ea4335" d="M24 4c-3.29 0-6.28 1.04-8.13 2.87l4.59 4.59C21.37 10.56 22.62 10 24 10V4z"/>
                            </svg>
                            Get directions
                        </a>
                        <button type="button" class="stop-alarm-shortcut" onclick="quickSetAlarmForStop(${stop.id})" title="Set Destination Alarm for this stop">
                            <i class="fa-solid fa-bell"></i> Set Alarm
                        </button>
                    </div>
                </div>

                <!-- Right Column: Departure -->
                <div class="stop-col-departure">
                    <span class="stop-time-scheduled">${schedDep}</span>
                    <span class="stop-time-actual on-time" id="actualDep-${stop.id}">${schedDep}</span>
                </div>
            </div>
        `;
    });

    container.innerHTML = html;

    // Trigger initial positioning once DOM is rendered
    setTimeout(() => {
        if (lastKnownLocation && lastKnownLocation.latitude) {
            updateTransitLiveProgress(
                parseFloat(lastKnownLocation.latitude),
                parseFloat(lastKnownLocation.longitude),
                lastKnownLocation.speed || 50,
                lastKnownLocation.time_ago || 'just now',
                null
            );
        } else if (stops.length > 0) {
            positionMovingBusBadge(0, 0, 0);
        }
    }, 50);
}

/**
 * Determine which segment and stop the bus is actively progressing towards
 * using perpendicular vector projection on the highway route
 */
function findNextApproachingStop(busLat, busLon) {
    if (!currentRouteStops || currentRouteStops.length === 0) return null;
    if (currentRouteStops.length === 1) {
        return {
            passedIdx: 0,
            approachingIdx: 0,
            targetStop: currentRouteStops[0],
            distKm: calculateHaversine(busLat, busLon, parseFloat(currentRouteStops[0].latitude), parseFloat(currentRouteStops[0].longitude)).toFixed(1),
            segmentFraction: 1,
            stopName: currentRouteStops[0].stopName || currentRouteStops[0].stop_name || 'Bus Stop'
        };
    }

    let bestSegmentIdx = 0;
    let minPerpDist = Infinity;
    let bestT = 0;

    for (let i = 0; i < currentRouteStops.length - 1; i++) {
        const p1 = currentRouteStops[i];
        const p2 = currentRouteStops[i + 1];
        const lat1 = parseFloat(p1.latitude), lon1 = parseFloat(p1.longitude);
        const lat2 = parseFloat(p2.latitude), lon2 = parseFloat(p2.longitude);

        const dLat = lat2 - lat1;
        const dLon = lon2 - lon1;
        const lenSq = dLat * dLat + dLon * dLon;

        let t = 0;
        if (lenSq > 0) {
            t = ((busLat - lat1) * dLat + (busLon - lon1) * dLon) / lenSq;
        }
        const tClamped = Math.max(0, Math.min(1, t));
        const projLat = lat1 + tClamped * dLat;
        const projLon = lon1 + tClamped * dLon;

        const distToSegment = calculateHaversine(busLat, busLon, projLat, projLon);
        if (distToSegment < minPerpDist) {
            minPerpDist = distToSegment;
            bestSegmentIdx = i;
            bestT = tClamped;
        }
    }

    let passedIdx = bestSegmentIdx;
    let approachingIdx = bestSegmentIdx + 1;
    let segmentFraction = bestT;

    // If bus is within 100m of the approaching stop, advance to next segment
    if (bestT >= 0.96 && approachingIdx < currentRouteStops.length - 1) {
        passedIdx = approachingIdx;
        approachingIdx = approachingIdx + 1;
        segmentFraction = 0;
    }

    const targetStop = currentRouteStops[approachingIdx];
    const distToTarget = calculateHaversine(busLat, busLon, parseFloat(targetStop.latitude), parseFloat(targetStop.longitude));

    return {
        passedIdx: passedIdx,
        approachingIdx: approachingIdx,
        targetStop: targetStop,
        distKm: distToTarget.toFixed(1),
        segmentFraction: segmentFraction,
        stopName: targetStop.stopName || targetStop.stop_name || 'Bus Stop'
    };
}

/**
 * Pixel-perfect alignment of the vertical line, green completed route progress,
 * and live moving bus icon badge centered over the station nodes
 */
function positionMovingBusBadge(passedIdx, approachingIdx, segmentFraction) {
    const list = document.getElementById('timelineStopsList');
    const badge = document.getElementById('movingBusBadge');
    const trackProgress = document.getElementById('transitTrackProgress');
    const trackLine = document.getElementById('transitTrackLine');
    if (!list || !badge || !currentRouteStops || currentRouteStops.length === 0) return;

    const listRect = list.getBoundingClientRect();
    const firstRow = document.getElementById(`timelineRow-${currentRouteStops[0].id}`);
    const lastRow = document.getElementById(`timelineRow-${currentRouteStops[currentRouteStops.length - 1].id}`);
    const firstNode = firstRow ? firstRow.querySelector('.stop-track-node') : null;
    const lastNode = lastRow ? lastRow.querySelector('.stop-track-node') : null;

    if (!firstNode) return;

    const fRect = firstNode.getBoundingClientRect();
    const startY = (fRect.top - listRect.top) + (fRect.height / 2);
    const lineX = (fRect.left - listRect.left) + (fRect.width / 2);

    // Position background route track line from first node to last node
    if (trackLine && lastNode) {
        const lRect = lastNode.getBoundingClientRect();
        const endY = (lRect.top - listRect.top) + (lRect.height / 2);
        trackLine.style.top = `${startY}px`;
        trackLine.style.height = `${Math.max(10, endY - startY)}px`;
        trackLine.style.left = `${lineX - 3}px`; // 6px width centered
    }

    // Calculate badge position interpolated along the current segment
    const pRow = document.getElementById(`timelineRow-${currentRouteStops[passedIdx].id}`);
    const aRow = document.getElementById(`timelineRow-${currentRouteStops[approachingIdx].id}`);
    const pNode = pRow ? pRow.querySelector('.stop-track-node') : null;
    const aNode = aRow ? aRow.querySelector('.stop-track-node') : null;

    let targetY = startY;
    if (pNode && aNode && passedIdx !== approachingIdx) {
        const pRect = pNode.getBoundingClientRect();
        const aRect = aNode.getBoundingClientRect();
        const pY = (pRect.top - listRect.top) + (pRect.height / 2);
        const aY = (aRect.top - listRect.top) + (aRect.height / 2);
        const frac = Math.max(0, Math.min(1, segmentFraction));
        targetY = pY + (aY - pY) * frac;
    } else if (aNode) {
        const aRect = aNode.getBoundingClientRect();
        targetY = (aRect.top - listRect.top) + (aRect.height / 2);
    }

    // Set moving badge position centered over line
    badge.style.display = 'flex';
    badge.style.top = `${targetY - 18}px`; // 36px badge centered
    badge.style.left = `${lineX - 18}px`;

    // Set green completed path
    if (trackProgress) {
        trackProgress.style.display = 'block';
        trackProgress.style.top = `${startY}px`;
        trackProgress.style.height = `${Math.max(0, targetY - startY)}px`;
        trackProgress.style.left = `${lineX - 3}px`;
    }
}

// Keep badge and vertical line aligned if window is resized
if (typeof window !== 'undefined' && window.addEventListener) {
    window.addEventListener('resize', () => {
        if (lastActiveNextInfo) {
            positionMovingBusBadge(
                lastActiveNextInfo.passedIdx,
                lastActiveNextInfo.approachingIdx,
                lastActiveNextInfo.segmentFraction
            );
        }
    });
}

/**
 * Update Screenshot 1 Timeline Progress & Moving Bus Badge + Sticky Bottom Bar
 */
function updateTransitLiveProgress(busLat, busLon, speedVal, timeAgoText, data) {
    const nextInfo = findNextApproachingStop(busLat, busLon);
    if (!nextInfo) return;

    lastActiveNextInfo = nextInfo;

    // 1. Update Bottom Sticky Bar
    const barText = document.getElementById('barNextStopText');
    const barTime = document.getElementById('barUpdatedText');

    if (barText) {
        barText.innerHTML = `<strong>${nextInfo.distKm} km</strong> to <strong>${escapeHtml(nextInfo.stopName)}</strong>`;
    }
    if (barTime) {
        barTime.innerText = `Updated ${timeAgoText} • Speed: ${speedVal || 50} km/h`;
    }

    const speedKmh = (speedVal && speedVal > 15) ? speedVal : 48;
    const minsAway = Math.max(1, Math.round((parseFloat(nextInfo.distKm) / speedKmh) * 60));

    // 2. Highlight Stops on Timeline (Passed vs Approaching vs Upcoming)
    currentRouteStops.forEach((stop, idx) => {
        const row = document.getElementById(`timelineRow-${stop.id}`);
        const actualArr = document.getElementById(`actualArr-${stop.id}`);
        const actualDep = document.getElementById(`actualDep-${stop.id}`);
        if (!row) return;

        row.classList.remove('stop-passed', 'stop-next', 'stop-upcoming');

        if (idx <= nextInfo.passedIdx) {
            row.classList.add('stop-passed');
            if (actualArr) {
                actualArr.className = 'stop-time-actual text-success fw-bold';
                actualArr.innerHTML = `<i class="fa-solid fa-check small me-1"></i>Departed`;
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual text-success fw-bold';
                actualDep.innerHTML = `<span class="badge bg-success-subtle text-success border border-success-subtle px-1 py-0.5">Departed</span>`;
            }
        } else if (idx === nextInfo.approachingIdx) {
            row.classList.add('stop-next');
            if (actualArr) {
                actualArr.className = 'stop-time-actual on-time';
                actualArr.innerHTML = `<span class="badge bg-primary text-white px-2 py-0.5 shadow-sm"><i class="fa-solid fa-bus small me-1"></i> In ${minsAway} min</span>`;
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual on-time';
                actualDep.innerHTML = `<span class="text-primary fw-bold">${stop.schedDep || ''}</span>`;
            }
            const distBadge = row.querySelector('.stop-dist-badge');
            if (distBadge) {
                distBadge.innerHTML = `<i class="fa-solid fa-location-arrow small text-primary me-1"></i>${nextInfo.distKm} km away`;
            }
        } else {
            row.classList.add('stop-upcoming');
            if (actualArr) {
                actualArr.className = 'stop-time-actual on-time';
                actualArr.innerHTML = `${stop.schedArr || ''} <span class="badge bg-success-subtle text-success small py-0 px-1">On Time</span>`;
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual text-muted';
                actualDep.innerHTML = `${stop.schedDep || ''}`;
            }
        }
    });

    // 3. Position the Live Moving Bus Badge along the vertical line
    positionMovingBusBadge(nextInfo.passedIdx, nextInfo.approachingIdx, nextInfo.segmentFraction);
}

/**
 * Update Screenshot 2 Callout Popup over the Bus Marker
 */
function updateBusMarkerPopup(data, lat, lon, timeAgoText, speedVal) {
    if (!busMarker) return;

    const busSelect = document.getElementById('busSelect');
    const selectedOption = busSelect ? busSelect.options[busSelect.selectedIndex] : null;
    const busNumber = selectedOption ? (selectedOption.getAttribute('data-number') || 'Bus') : 'KA-14-PES-101';
    const busName = selectedOption ? (selectedOption.getAttribute('data-name') || 'PESITM Bus') : 'PESITM Campus Express';

    const nextInfo = findNextApproachingStop(lat, lon);
    const distText = nextInfo ? `${nextInfo.distKm} km to ${nextInfo.stopName}` : 'In Transit';
    const isDelayed = false;
    const delayStatus = isDelayed ? 'Delayed' : 'No Delay';

    const popupHtml = `
        <div class="train-style-popup">
            <div class="popup-bus-title">${escapeHtml(busNumber)}: ${escapeHtml(busName)}</div>
            <div class="popup-bus-dist">${escapeHtml(distText)}</div>
            <div class="popup-bus-status ${isDelayed ? 'delayed' : 'no-delay'}">${delayStatus}</div>
            <a href="https://www.google.com/maps/search/?api=1&query=${lat},${lon}" target="_blank" class="popup-gmaps-link">
                <svg viewBox="0 0 48 48" width="16" height="16" style="flex-shrink:0;">
                    <path fill="#4885ed" d="M24 4c-7.73 0-14 6.27-14 14 0 10.5 14 26 14 26s14-15.5 14-26c0-7.73-6.27-14-14-14zm0 19c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"/>
                    <path fill="#34a853" d="M24 23c-2.76 0-5-2.24-5-5 0-.58.11-1.13.29-1.64L14.7 11.77C12.38 14.12 11 17.37 11 21c0 6.84 5.34 14.93 13 22.86V23z"/>
                    <path fill="#fbbc05" d="M24 4v9c1.38 0 2.63.56 3.54 1.46l4.59-4.59C30.28 8.04 27.29 7 24 4z"/>
                    <path fill="#ea4335" d="M24 4c-3.29 0-6.28 1.04-8.13 2.87l4.59 4.59C21.37 10.56 22.62 10 24 10V4z"/>
                </svg>
                View in Google Maps
            </a>
        </div>
    `;

    busMarker.setPopupContent(popupHtml);
}

/**
 * 1-Click quick set destination alarm from any stop row in Timeline
 */
function quickSetAlarmForStop(stopId) {
    const alarmSelect = document.getElementById('alarmStopSelect');
    if (alarmSelect) {
        alarmSelect.value = stopId;
    }
    const alarmCard = document.getElementById('destinationAlarmCard');
    if (alarmCard) {
        alarmCard.scrollIntoView({ behavior: 'smooth', block: 'center' });
        alarmCard.classList.add('alarm-armed');
        setTimeout(() => {
            if (!destinationAlarm.active) alarmCard.classList.remove('alarm-armed');
        }, 1500);
    }
}
