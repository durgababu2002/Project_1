// Determine API base URLs dynamically so the dashboard works out of the box
// on localhost, file://, or accessed remotely via LAN IP / server hostname.
const HOSTNAME = (window.location.protocol.startsWith('http') && window.location.hostname)
    ? window.location.hostname
    : 'localhost';

const BASE_URL = (window.location.protocol.startsWith('http') && window.location.port === '8080')
    ? window.location.origin
    : `${window.location.protocol.startsWith('http') ? window.location.protocol : 'http:'}//${HOSTNAME}:8080`;

const TARGET_API_URL = `${window.location.protocol.startsWith('http') ? window.location.protocol : 'http:'}//${HOSTNAME}:8081`;

function escapeHtml(value) {
    if (value === null || value === undefined) return '';
    return String(value)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

// ------------------------------------------------------------------
// JWT Auth State & Helper
// ------------------------------------------------------------------
let authState = {
    token: sessionStorage.getItem('resilience_jwt') || null,
    username: sessionStorage.getItem('resilience_user') || null,
    role: sessionStorage.getItem('resilience_role') || null
};

function saveAuth(token, username, role) {
    authState = { token, username, role };
    if (token) {
        sessionStorage.setItem('resilience_jwt', token);
        sessionStorage.setItem('resilience_user', username);
        sessionStorage.setItem('resilience_role', role);
    } else {
        sessionStorage.removeItem('resilience_jwt');
        sessionStorage.removeItem('resilience_user');
        sessionStorage.removeItem('resilience_role');
    }
    renderAuthBar();
}

function renderAuthBar() {
    const loggedOut = document.getElementById('authLoggedOut');
    const loggedIn = document.getElementById('authLoggedIn');
    if (authState.token) {
        loggedOut.classList.add('hidden');
        loggedIn.classList.remove('hidden');
        document.getElementById('authUserLabel').textContent = authState.username;
        const badge = document.getElementById('authRoleBadge');
        badge.textContent = authState.role;
        badge.className = authState.role === 'ENGINEER' ? 'badge completed' : 'badge running';
    } else {
        loggedOut.classList.remove('hidden');
        loggedIn.classList.add('hidden');
    }
}

async function authFetch(url, options = {}) {
    const headers = new Headers(options.headers || {});
    if (authState.token) {
        headers.set('Authorization', `Bearer ${authState.token}`);
    }
    const res = await fetch(url, { ...options, headers });
    if (res.status === 401) {
        saveAuth(null, null, null);
        throw new Error('Authentication required: sign in with an ENGINEER account in the header.');
    }
    if (res.status === 403) {
        throw new Error('Access denied: ENGINEER role is required for this action.');
    }
    return res;
}

document.getElementById('btnLogin').addEventListener('click', async () => {
    const username = document.getElementById('authUsername').value.trim();
    const password = document.getElementById('authPassword').value;
    try {
        const res = await fetch(`${BASE_URL}/api/auth/login`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ username, password })
        });
        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            throw new Error(err.detail || 'Invalid username or password');
        }
        const data = await res.json();
        saveAuth(data.token, data.username, data.role);
    } catch (e) {
        alert(e.message || 'Sign in failed');
    }
});

document.getElementById('btnLogout').addEventListener('click', () => {
    saveAuth(null, null, null);
});

renderAuthBar();

// ------------------------------------------------------------------
// Setup Chart.js (Avg Latency vs p99 Latency)
// ------------------------------------------------------------------
const ctx = document.getElementById('metricsChart').getContext('2d');
Chart.defaults.color = '#94a3b8';
Chart.defaults.font.family = 'Inter';

const metricsChart = new Chart(ctx, {
    type: 'line',
    data: {
        labels: [],
        datasets: [
            {
                label: 'Avg Latency (ms)',
                data: [],
                borderColor: '#3b82f6',
                backgroundColor: 'rgba(59, 130, 246, 0.1)',
                borderWidth: 2,
                fill: true,
                tension: 0.35
            },
            {
                label: 'p99 Latency (ms)',
                data: [],
                borderColor: '#f59e0b',
                backgroundColor: 'rgba(245, 158, 11, 0.05)',
                borderWidth: 2,
                fill: false,
                tension: 0.35
            }
        ]
    },
    options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: {
            legend: {
                display: true,
                labels: { color: '#cbd5e1', boxWidth: 12 }
            }
        },
        scales: {
            y: {
                beginAtZero: true,
                grid: { color: 'rgba(255, 255, 255, 0.05)' }
            },
            x: {
                grid: { display: false },
                ticks: { maxTicksLimit: 10 }
            }
        },
        animation: false
    }
});

// UI Elements
const connectionDot = document.getElementById('connectionDot');
const connectionText = document.getElementById('connectionText');
const btnStart = document.getElementById('btnStart');
const btnStop = document.getElementById('btnStop');

const latencySlider = document.getElementById('latencySlider');
const latencyValue = document.getElementById('latencyValue');
const errorSlider = document.getElementById('errorSlider');
const errorValue = document.getElementById('errorValue');

const rpsValue = document.getElementById('rpsValue');
const latencyAvgValue = document.getElementById('latencyAvgValue');
const errorRateValue = document.getElementById('errorRateValue');

const chaosTypeSelect = document.getElementById('chaosTypeSelect');
const chaosTypeDesc = document.getElementById('chaosTypeDesc');
const chaosScopeSelect = document.getElementById('chaosScopeSelect');
const chaosDurationInput = document.getElementById('chaosDurationInput');
const chaosIntensityInputs = document.getElementById('chaosIntensityInputs');
const btnLaunchChaos = document.getElementById('btnLaunchChaos');
const btnPanicRollback = document.getElementById('btnPanicRollback');
const activeChaosSection = document.getElementById('activeChaosSection');
const activeChaosList = document.getElementById('activeChaosList');

const resilienceModeBadge = document.getElementById('resilienceModeBadge');
const btnToggleResilience = document.getElementById('btnToggleResilience');
const btnResetResilience = document.getElementById('btnResetResilience');
let resilienceEnabled = false;

let isRunning = false;
let currentTestId = null;
let latestSlaData = { p50: 0, p95: 0, p99: 0, min: 0, max: 0, error_rate: 0, sample_count: 0 };
let chaosLibrary = {};
let loadTestsCache = [];
let chaosExperimentsCache = [];
let testsPage = 0;
let testsTotalPages = 1;
let chaosPage = 0;
let chaosTotalPages = 1;

// Legacy per-request fallback counters (used only if non-summary messages arrive)
let summaryMode = false;
let requestsCount = 0;
let errorsCount = 0;
let totalLatency = 0;
let lastReset = Date.now();
let isZeroed = false;

let stompClient = null;
let wsSocket = null;
let reconnectTimer = null;
let useNativeWs = (window.location.protocol === 'file:');

function connectWebSocket() {
    if (reconnectTimer) {
        clearTimeout(reconnectTimer);
        reconnectTimer = null;
    }

    try { if (stompClient) { stompClient.disconnect(function() {}); } } catch(e) {}
    try { if (wsSocket) { wsSocket.close(); } } catch(e) {}
    stompClient = null;
    wsSocket = null;

    try {
        if (useNativeWs) {
            const wsProto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
            wsSocket = new WebSocket(`${wsProto}//${HOSTNAME}:8080/ws`);
        } else {
            wsSocket = new SockJS(`${BASE_URL}/ws`);
        }

        stompClient = Stomp.over(wsSocket);
        stompClient.debug = null;

        stompClient.connect({}, function () {
            connectionDot.className = 'dot connected';
            connectionText.textContent = 'Connected to Control Plane';

            stompClient.subscribe('/topic/metrics', function (message) {
                try {
                    const metric = JSON.parse(message.body);
                    processMetric(metric);
                } catch(e) {
                    console.error("Failed to parse metric:", e);
                }
            });

            stompClient.subscribe('/topic/sla', function (message) {
                try {
                    const sla = JSON.parse(message.body);
                    renderSlaStatus(sla);
                } catch(e) {
                    console.error("Failed to parse SLA payload:", e);
                }
            });

            stompClient.subscribe('/topic/alerts', function (message) {
                try {
                    const alert = JSON.parse(message.body);
                    showSlaAlert(alert);
                } catch(e) {
                    console.error("Failed to parse alert:", e);
                }
            });
        }, function(error) {
            console.error("STOMP connection error:", error);
            if (!useNativeWs) {
                useNativeWs = true;
            }
            connectionDot.className = 'dot disconnected';
            connectionText.textContent = 'Disconnected (Retrying...)';
            reconnectTimer = setTimeout(connectWebSocket, 3000);
        });
    } catch(e) {
        console.error("WebSocket setup error:", e);
        if (!useNativeWs) {
            useNativeWs = true;
        }
        connectionDot.className = 'dot disconnected';
        connectionText.textContent = 'Disconnected (Retrying...)';
        reconnectTimer = setTimeout(connectWebSocket, 3000);
    }
}

connectWebSocket();

function pushChartPoint(avgLatency, p99Latency) {
    const timeLabel = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    metricsChart.data.labels.push(timeLabel);
    metricsChart.data.datasets[0].data.push(Math.round(avgLatency * 10) / 10);
    metricsChart.data.datasets[1].data.push(Math.round((p99Latency || 0) * 10) / 10);

    if (metricsChart.data.labels.length > 50) {
        metricsChart.data.labels.shift();
        metricsChart.data.datasets[0].data.shift();
        metricsChart.data.datasets[1].data.shift();
    }
    metricsChart.update();
}

function processMetric(metric) {
    if (typeof metric === 'string') {
        try { metric = JSON.parse(metric); } catch(e) { return; }
    }

    if (metric && metric.type === 'summary') {
        summaryMode = true;
        const rps = Math.round(Number(metric.rps) || 0);
        const avgLatency = Math.round(Number(metric.avg_latency_ms) || 0);
        const errRate = (Number(metric.error_rate_percent) || 0).toFixed(2);

        rpsValue.innerHTML = `${rps} <span class="unit">req/s</span>`;
        latencyAvgValue.innerHTML = `${avgLatency} <span class="unit">ms</span>`;
        errorRateValue.innerHTML = `${errRate} <span class="unit">%</span>`;

        pushChartPoint(avgLatency, latestSlaData.p99 || avgLatency);
        return;
    }

    requestsCount++;
    const respTime = parseFloat(metric.response_time) || 0;
    totalLatency += respTime;
    if (metric.status === 'failure' || (metric.status_code && metric.status_code >= 500)) {
        errorsCount++;
    }
}

setInterval(() => {
    if (summaryMode) return;
    if (requestsCount === 0) {
        if (isZeroed) {
            lastReset = Date.now();
            return;
        }
        isZeroed = true;
    } else {
        isZeroed = false;
    }

    const now = Date.now();
    const elapsedSec = Math.max((now - lastReset) / 1000, 0.1);
    const rps = Math.round(requestsCount / elapsedSec);
    const avgLatency = Math.round(totalLatency / Math.max(requestsCount, 1));
    const errorRate = ((errorsCount / Math.max(requestsCount, 1)) * 100).toFixed(2);

    rpsValue.innerHTML = `${rps} <span class="unit">req/s</span>`;
    latencyAvgValue.innerHTML = `${avgLatency} <span class="unit">ms</span>`;
    errorRateValue.innerHTML = `${errorRate} <span class="unit">%</span>`;

    pushChartPoint(avgLatency, latestSlaData.p99 || avgLatency);

    requestsCount = 0;
    errorsCount = 0;
    totalLatency = 0;
    lastReset = now;
}, 1000);

// SLA engine helpers
function updateSlaLimits() {
    const p99 = parseFloat(document.getElementById('slaLimitP99Input').value) || 500;
    const err = parseFloat(document.getElementById('slaLimitErrInput').value) || 1;
    document.getElementById('slaLimitP99').textContent = p99;
    document.getElementById('slaLimitErr').textContent = err;
    return { p99, err };
}
updateSlaLimits();

function renderSlaStatus(data) {
    if (!data) return;
    latestSlaData = data;
    const ms = (v) => `${Math.round((Number(v) || 0) * 10) / 10} <span class="unit">ms</span>`;
    document.getElementById('slaP50').innerHTML = ms(data.p50);
    document.getElementById('slaP95').innerHTML = ms(data.p95);
    document.getElementById('slaP99').innerHTML = ms(data.p99);
    document.getElementById('slaMin').innerHTML = ms(data.min);
    document.getElementById('slaMax').innerHTML = ms(data.max);
    document.getElementById('slaErrRate').innerHTML = `${((Number(data.error_rate) || 0) * 100).toFixed(2)} <span class="unit">%</span>`;
    document.getElementById('slaSamples').textContent = data.sample_count || 0;
}

async function refreshSlaStatus() {
    try {
        const res = await fetch(`${BASE_URL}/api/sla/status`);
        if (!res.ok) return;
        const data = await res.json();
        renderSlaStatus(data);
    } catch(e) {
        // Control Plane not reachable yet
    }
}
refreshSlaStatus();

function showSlaAlert(alert) {
    document.getElementById('alertReason').textContent = alert.reason || 'SLA limits exceeded';
    document.getElementById('alertActions').textContent =
        'Auto-remediation: ' + (alert.actions || []).join(' · ');
    document.getElementById('alertBanner').classList.remove('hidden');
    if (isRunning) {
        btnStart.disabled = false;
        btnStop.disabled = true;
        isRunning = false;
    }
    latencySlider.value = 0;
    latencyValue.textContent = '0 ms';
    errorSlider.value = 0;
    errorValue.textContent = '0%';
    refreshAllHistory();
}

document.getElementById('alertDismiss').addEventListener('click', () => {
    document.getElementById('alertBanner').classList.add('hidden');
});

// ------------------------------------------------------------------
// Resilience4j Shield Controls
// ------------------------------------------------------------------
function renderResilienceStatus(data) {
    if (!data) return;
    resilienceEnabled = Boolean(data.enabled);
    resilienceModeBadge.textContent = resilienceEnabled ? 'ENABLED' : 'DISABLED';
    resilienceModeBadge.className = resilienceEnabled ? 'badge completed' : 'badge failed';
    btnToggleResilience.textContent = resilienceEnabled ? 'Disable Shield' : 'Enable Shield';
    btnToggleResilience.className = resilienceEnabled ? 'btn danger compact' : 'btn primary compact';

    document.getElementById('cbStateValue').textContent = data.circuitBreakerState || 'CLOSED';
    const failRate = typeof data.failureRate === 'number' && data.failureRate >= 0
        ? `${data.failureRate.toFixed(1)}%`
        : '0.0%';
    document.getElementById('cbFailureRate').textContent = failRate;
    document.getElementById('bhAvailable').textContent = data.bulkheadAvailableCalls ?? '—';
    document.getElementById('fallbackCountValue').textContent = data.fallbackCount ?? 0;
}

async function refreshResilienceStatus() {
    try {
        const res = await fetch(`${BASE_URL}/api/resilience/status`);
        if (!res.ok) return;
        renderResilienceStatus(await res.json());
    } catch(e) {
        // Ignore when offline
    }
}

btnToggleResilience.addEventListener('click', async () => {
    try {
        const res = await authFetch(`${BASE_URL}/api/resilience/toggle?enabled=${!resilienceEnabled}`, {
            method: 'POST'
        });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        renderResilienceStatus(await res.json());
    } catch(e) {
        alert(e.message || 'Failed to toggle Resilience4j shield');
    }
});

btnResetResilience.addEventListener('click', async () => {
    try {
        const res = await authFetch(`${BASE_URL}/api/resilience/reset`, { method: 'POST' });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        renderResilienceStatus(await res.json());
    } catch(e) {
        alert(e.message || 'Failed to reset Circuit Breaker');
    }
});

// ------------------------------------------------------------------
// Load Test Controls
// ------------------------------------------------------------------
btnStart.addEventListener('click', async () => {
    try {
        const sla = updateSlaLimits();
        const name = (document.getElementById('testNameInput').value || '').trim() || 'UI Triggered Test';
        const targetUsers = Math.max(1, parseInt(document.getElementById('targetUsersInput').value, 10) || 50);
        const spawnRate = Math.max(1, parseInt(document.getElementById('spawnRateInput').value, 10) || 10);

        const res = await authFetch(`${BASE_URL}/api/tests/start`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                name,
                targetUsers,
                spawnRate,
                slaMaxP99Latency: sla.p99,
                slaMaxErrorRate: sla.err
            })
        });
        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            throw new Error(err.detail || `HTTP ${res.status}`);
        }
        const data = await res.json();
        currentTestId = data.id;

        btnStart.disabled = true;
        btnStop.disabled = false;
        isRunning = true;

        document.getElementById('alertBanner').classList.add('hidden');
        requestsCount = 0;
        errorsCount = 0;
        totalLatency = 0;
        lastReset = Date.now();
        isZeroed = false;

        metricsChart.data.labels = [];
        metricsChart.data.datasets[0].data = [];
        metricsChart.data.datasets[1].data = [];
        metricsChart.update();

        testsPage = 0;
        refreshAllHistory();
    } catch(e) {
        console.error(e);
        alert(e.message || "Failed to start test. Is Control Plane running?");
    }
});

btnStop.addEventListener('click', async () => {
    if (!currentTestId) return;
    try {
        await authFetch(`${BASE_URL}/api/tests/${currentTestId}/stop`, { method: 'POST' });
        btnStart.disabled = false;
        btnStop.disabled = true;
        isRunning = false;
        refreshAllHistory();
    } catch(e) {
        alert(e.message || 'Failed to stop test');
    }
});

// Quick Legacy Chaos Sliders (direct Target API)
latencySlider.addEventListener('input', (e) => {
    latencyValue.textContent = `${e.target.value} ms`;
});

latencySlider.addEventListener('change', async (e) => {
    try {
        await fetch(`${TARGET_API_URL}/api/products/chaos/delay?ms=${e.target.value}`, { method: 'POST' });
    } catch(e) {
        console.error(e);
    }
});

errorSlider.addEventListener('input', (e) => {
    errorValue.textContent = `${e.target.value}%`;
});

errorSlider.addEventListener('change', async (e) => {
    const val = e.target.value;
    try {
        await fetch(`${TARGET_API_URL}/api/products/chaos/errors?active=${val > 0}&ratePercent=${val}`, { method: 'POST' });
    } catch(e) {
        console.error(e);
    }
});

// ------------------------------------------------------------------
// Week 3 Chaos Game-Day Library & Launcher
// ------------------------------------------------------------------
async function loadChaosLibrary() {
    try {
        const res = await fetch(`${BASE_URL}/api/chaos/library`);
        if (!res.ok) return;
        chaosLibrary = await res.json();
        const keys = Object.keys(chaosLibrary).sort();
        chaosTypeSelect.innerHTML = keys.map(k =>
            `<option value="${escapeHtml(k)}">${escapeHtml(chaosLibrary[k].name || k)}</option>`
        ).join('');
        renderChaosTypeFields();
    } catch(e) {
        console.error("Failed to load chaos library:", e);
    }
}

function renderChaosTypeFields() {
    const type = chaosTypeSelect.value;
    const def = chaosLibrary[type];
    if (!def) {
        chaosTypeDesc.textContent = '';
        chaosIntensityInputs.innerHTML = '';
        return;
    }
    chaosTypeDesc.textContent = def.description || '';
    chaosDurationInput.value = def.defaultDurationSeconds || 30;

    const keys = def.intensityKeys || [];
    const defaults = def.defaults || {};
    if (keys.length === 0) {
        chaosIntensityInputs.innerHTML = '<p class="hint">No extra intensity parameters needed.</p>';
        return;
    }
    chaosIntensityInputs.innerHTML = keys.map(key => `
        <label class="field-col">
            <span>${escapeHtml(key)}</span>
            <input type="number" class="chaos-intensity-input" data-key="${escapeHtml(key)}" value="${escapeHtml(defaults[key] ?? 0)}" min="0">
        </label>
    `).join('');
}

chaosTypeSelect.addEventListener('change', renderChaosTypeFields);

btnLaunchChaos.addEventListener('click', async () => {
    const type = chaosTypeSelect.value;
    const scope = chaosScopeSelect.value;
    const durationSeconds = Math.max(1, parseInt(chaosDurationInput.value, 10) || 30);
    const intensity = {};
    document.querySelectorAll('.chaos-intensity-input').forEach(inp => {
        intensity[inp.dataset.key] = parseInt(inp.value, 10) || 0;
    });

    try {
        const res = await authFetch(`${BASE_URL}/api/chaos/experiments`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                name: (chaosLibrary[type]?.name || type) + ' (' + scope + ')',
                type,
                scope,
                durationSeconds,
                intensity
            })
        });
        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            throw new Error(err.detail || `HTTP ${res.status}`);
        }
        chaosPage = 0;
        await refreshAllHistory();
    } catch(e) {
        console.error(e);
        alert(e.message || "Failed to launch chaos experiment.");
    }
});

btnPanicRollback.addEventListener('click', async () => {
    try {
        await authFetch(`${BASE_URL}/api/chaos/experiments/rollback-all`, { method: 'POST' });
        latencySlider.value = 0;
        latencyValue.textContent = '0 ms';
        errorSlider.value = 0;
        errorValue.textContent = '0%';
        await refreshAllHistory();
    } catch(e) {
        alert(e.message || 'Panic rollback failed');
    }
});

async function stopChaosExperiment(id) {
    try {
        await authFetch(`${BASE_URL}/api/chaos/experiments/${id}/stop`, { method: 'POST' });
        await refreshAllHistory();
    } catch(e) {
        alert(e.message || 'Failed to stop experiment');
    }
}

// ------------------------------------------------------------------
// History & Pagination
// ------------------------------------------------------------------
function statusBadge(status) {
    const s = (status || 'UNKNOWN').toUpperCase();
    const cls = s.toLowerCase().replace(/_/g, '-');
    return `<span class="badge ${escapeHtml(cls)}">${escapeHtml(s)}</span>`;
}

function formatDuration(startedAt, endedAt) {
    if (!startedAt) return '—';
    const end = endedAt || Date.now();
    const sec = Math.max(0, Math.round((end - startedAt) / 1000));
    return `${sec}s`;
}

function parseSnapshot(jsonStr) {
    if (!jsonStr) return null;
    try { return JSON.parse(jsonStr); } catch(e) { return null; }
}

function formatSnapDelta(beforeJson, afterJson) {
    const b = parseSnapshot(beforeJson);
    const a = parseSnapshot(afterJson);
    if (!b && !a) return '—';
    const bStr = b ? `${Math.round(b.p99 || 0)}ms / ${((b.error_rate || 0) * 100).toFixed(1)}%` : '—';
    const aStr = a ? `${Math.round(a.p99 || 0)}ms / ${((a.error_rate || 0) * 100).toFixed(1)}%` : 'pending';
    return `${escapeHtml(bStr)} → ${escapeHtml(aStr)}`;
}

function renderActiveChaos(experiments) {
    const running = experiments.filter(e => e.status === 'RUNNING');
    if (running.length === 0) {
        activeChaosSection.classList.add('hidden');
        activeChaosList.innerHTML = '';
        return;
    }
    activeChaosSection.classList.remove('hidden');
    const now = Date.now();
    activeChaosList.innerHTML = running.map(exp => {
        const expiresAt = (exp.startedAt || now) + (exp.durationSeconds || 30) * 1000;
        const remaining = Math.max(0, Math.ceil((expiresAt - now) / 1000));
        return `
            <div class="active-chaos-card">
                <div class="active-chaos-meta">
                    <strong>${escapeHtml(exp.name || exp.type)}</strong>
                    <span>${escapeHtml(exp.scope)} · ${remaining}s left</span>
                </div>
                <button class="btn danger compact stop-chaos-btn" data-id="${escapeHtml(exp.id)}">Stop</button>
            </div>
        `;
    }).join('');

    activeChaosList.querySelectorAll('.stop-chaos-btn').forEach(btn => {
        btn.addEventListener('click', () => stopChaosExperiment(btn.dataset.id));
    });
}

function renderLoadTestsTable(tests) {
    const body = document.getElementById('loadTestsBody');
    if (!tests || tests.length === 0) {
        body.innerHTML = '<tr><td colspan="7" class="empty-row">No load tests recorded yet.</td></tr>';
        return;
    }
    body.innerHTML = tests.map(t => `
        <tr>
            <td>#${escapeHtml(t.id)}</td>
            <td>${escapeHtml(t.name || 'Unnamed')}</td>
            <td>${escapeHtml(t.targetUsers)} / ${escapeHtml(t.spawnRate)}s</td>
            <td>p99 ≤ ${escapeHtml(t.slaMaxP99Latency)}ms · err ≤ ${escapeHtml(t.slaMaxErrorRate)}%</td>
            <td>${statusBadge(t.status)}</td>
            <td>${formatDuration(t.startedAt, t.endedAt)}</td>
            <td>${escapeHtml(t.breachReason || '—')}</td>
        </tr>
    `).join('');
}

function renderChaosHistoryTable(experiments) {
    const body = document.getElementById('chaosHistoryBody');
    if (!experiments || experiments.length === 0) {
        body.innerHTML = '<tr><td colspan="8" class="empty-row">No chaos experiments recorded yet.</td></tr>';
        return;
    }
    body.innerHTML = experiments.map(e => `
        <tr>
            <td>#${escapeHtml(e.id)}</td>
            <td>${escapeHtml(e.name || e.type)}</td>
            <td><code>${escapeHtml(e.type)}</code></td>
            <td>${escapeHtml(e.scope)}</td>
            <td>${escapeHtml(e.durationSeconds)}s</td>
            <td>${statusBadge(e.status)}</td>
            <td>${formatSnapDelta(e.metricsBeforeJson, e.metricsAfterJson)}</td>
            <td>${escapeHtml(e.note || '—')}</td>
        </tr>
    `).join('');
}

function updatePaginationControls() {
    document.getElementById('testsPageInfo').textContent =
        `Page ${testsPage + 1} of ${Math.max(1, testsTotalPages)}`;
    document.getElementById('btnTestsPrev').disabled = testsPage <= 0;
    document.getElementById('btnTestsNext').disabled = testsPage + 1 >= testsTotalPages;

    document.getElementById('chaosPageInfo').textContent =
        `Page ${chaosPage + 1} of ${Math.max(1, chaosTotalPages)}`;
    document.getElementById('btnChaosPrev').disabled = chaosPage <= 0;
    document.getElementById('btnChaosNext').disabled = chaosPage + 1 >= chaosTotalPages;
}

async function refreshAllHistory() {
    try {
        const [testsRes, chaosRes] = await Promise.all([
            fetch(`${BASE_URL}/api/tests/paged?page=${testsPage}&size=10`),
            fetch(`${BASE_URL}/api/chaos/experiments/paged?page=${chaosPage}&size=10`)
        ]);
        if (testsRes.ok) {
            const pageData = await testsRes.json();
            loadTestsCache = pageData.content || [];
            testsTotalPages = pageData.totalPages || 1;
            renderLoadTestsTable(loadTestsCache);
            const activeRun = loadTestsCache.find(t => t.status === 'RUNNING');
            if (activeRun) {
                currentTestId = activeRun.id;
                isRunning = true;
                btnStart.disabled = true;
                btnStop.disabled = false;
            }
        }
        if (chaosRes.ok) {
            const pageData = await chaosRes.json();
            chaosExperimentsCache = pageData.content || [];
            chaosTotalPages = pageData.totalPages || 1;
            renderChaosHistoryTable(chaosExperimentsCache);
            renderActiveChaos(chaosExperimentsCache);
        }
        updatePaginationControls();
    } catch(e) {
        // Control Plane offline
    }
}

document.getElementById('btnTestsPrev').addEventListener('click', () => {
    if (testsPage > 0) { testsPage--; refreshAllHistory(); }
});
document.getElementById('btnTestsNext').addEventListener('click', () => {
    if (testsPage + 1 < testsTotalPages) { testsPage++; refreshAllHistory(); }
});
document.getElementById('btnChaosPrev').addEventListener('click', () => {
    if (chaosPage > 0) { chaosPage--; refreshAllHistory(); }
});
document.getElementById('btnChaosNext').addEventListener('click', () => {
    if (chaosPage + 1 < chaosTotalPages) { chaosPage++; refreshAllHistory(); }
});

setInterval(() => {
    const hasRunningChaos = chaosExperimentsCache.some(e => e.status === 'RUNNING');
    if (hasRunningChaos) {
        renderActiveChaos(chaosExperimentsCache);
        refreshAllHistory();
    }
    if (isRunning || hasRunningChaos) {
        refreshResilienceStatus();
    }
}, 4000);

// History tabs
const tabLoadTests = document.getElementById('tabLoadTests');
const tabChaosHistory = document.getElementById('tabChaosHistory');
const loadTestsView = document.getElementById('loadTestsView');
const chaosHistoryView = document.getElementById('chaosHistoryView');

tabLoadTests.addEventListener('click', () => {
    tabLoadTests.classList.add('active');
    tabChaosHistory.classList.remove('active');
    loadTestsView.classList.remove('hidden');
    chaosHistoryView.classList.add('hidden');
});

tabChaosHistory.addEventListener('click', () => {
    tabChaosHistory.classList.add('active');
    tabLoadTests.classList.remove('active');
    chaosHistoryView.classList.remove('hidden');
    loadTestsView.classList.add('hidden');
});

document.getElementById('btnRefreshHistory').addEventListener('click', () => {
    refreshAllHistory();
    refreshResilienceStatus();
});

document.getElementById('btnExportReport').addEventListener('click', () => {
    const report = {
        exportedAt: new Date().toISOString(),
        currentSla: latestSlaData,
        loadTests: loadTestsCache,
        chaosExperiments: chaosExperimentsCache
    };
    const blob = new Blob([JSON.stringify(report, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `resilience-report-${new Date().toISOString().replace(/[:.]/g, '-')}.json`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
});

// Initial load
loadChaosLibrary();
refreshAllHistory();
refreshResilienceStatus();
