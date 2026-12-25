// Determine API base URLs dynamically so the dashboard works out of the box
// on localhost, file://, or accessed remotely via LAN IP / server hostname.
const HOSTNAME = (window.location.protocol.startsWith('http') && window.location.hostname)
    ? window.location.hostname
    : 'localhost';

const BASE_URL = (window.location.protocol.startsWith('http') && window.location.port === '8080')
    ? window.location.origin
    : `${window.location.protocol.startsWith('http') ? window.location.protocol : 'http:'}//${HOSTNAME}:8080`;

document.getElementById('jaegerLink').href = `http://${HOSTNAME}:16686`;
document.getElementById('grafanaLink').href = `http://${HOSTNAME}:3000`;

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
// Chart.js (Avg Latency vs p99 Latency)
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
            y: { beginAtZero: true, grid: { color: 'rgba(255, 255, 255, 0.05)' } },
            x: { grid: { display: false }, ticks: { maxTicksLimit: 10 } }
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

const chaosTargetSelect = document.getElementById('chaosTargetSelect');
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
const btnTogglePolicyDrawer = document.getElementById('btnTogglePolicyDrawer');
const policyTunerDrawer = document.getElementById('policyTunerDrawer');

const playbookSelect = document.getElementById('playbookSelect');
const playbookDesc = document.getElementById('playbookDesc');
const btnLaunchPlaybook = document.getElementById('btnLaunchPlaybook');
const activePlaybookBox = document.getElementById('activePlaybookBox');
const btnStopPlaybook = document.getElementById('btnStopPlaybook');

let resilienceEnabled = false;
let isRunning = false;
let currentTestId = null;
let activePlaybookRunId = null;
let latestSlaData = { p50: 0, p95: 0, p99: 0, min: 0, max: 0, error_rate: 0, sample_count: 0 };
let chaosLibrary = {};
let playbookLibrary = [];
let loadTestsCache = [];
let chaosExperimentsCache = [];
let playbookRunsCache = [];
let alertDeliveriesCache = [];
let testsPage = 0;
let testsTotalPages = 1;
let chaosPage = 0;
let chaosTotalPages = 1;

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
                try { processMetric(JSON.parse(message.body)); } catch(e) {}
            });

            stompClient.subscribe('/topic/sla', function (message) {
                try { renderSlaStatus(JSON.parse(message.body)); } catch(e) {}
            });

            stompClient.subscribe('/topic/alerts', function (message) {
                try { showSlaAlert(JSON.parse(message.body)); } catch(e) {}
            });

            stompClient.subscribe('/topic/playbooks', function (message) {
                try {
                    const run = JSON.parse(message.body);
                    renderActivePlaybook(run);
                    refreshPlaybooks();
                    if (run.status === 'COMPLETED' || run.status === 'FAILED' || run.status === 'STOPPED') {
                        refreshAllHistory();
                        refreshResilienceStatus();
                    }
                } catch(e) {}
            });
        }, function() {
            if (!useNativeWs) useNativeWs = true;
            connectionDot.className = 'dot disconnected';
            connectionText.textContent = 'Disconnected (Retrying...)';
            reconnectTimer = setTimeout(connectWebSocket, 3000);
        });
    } catch(e) {
        if (!useNativeWs) useNativeWs = true;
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
        if (metric.profile) {
            document.getElementById('activeProfileLabel').textContent = metric.profile;
        }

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
        if (isZeroed) { lastReset = Date.now(); return; }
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

    requestsCount = 0; errorsCount = 0; totalLatency = 0; lastReset = now;
}, 1000);

// ------------------------------------------------------------------
// SLA, Per-Endpoint Breakdown, & SRE Error Budget
// ------------------------------------------------------------------
function updateSlaLimits() {
    const p99 = parseFloat(document.getElementById('slaLimitP99Input').value) || 500;
    const err = parseFloat(document.getElementById('slaLimitErrInput').value) || 1;
    const slo = parseFloat(document.getElementById('sloTargetInput').value) || 99.9;
    const warmup = parseInt(document.getElementById('warmupSecondsInput').value, 10) || 0;
    const consecutive = Math.max(1, parseInt(document.getElementById('consecutiveBreachesInput').value, 10) || 1);
    document.getElementById('slaLimitP99').textContent = p99;
    document.getElementById('slaLimitErr').textContent = err;
    return { p99, err, slo, warmup, consecutive };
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

    // Render SRE Error Budget Gauge
    const eb = data.error_budget;
    if (eb) {
        const rem = Math.max(0, Math.min(100, Number(eb.budget_remaining_percent ?? 100)));
        document.getElementById('budgetRemainingValue').innerHTML = `${Math.round(rem)} <span class="unit">%</span>`;
        const fill = document.getElementById('budgetBarFill');
        fill.style.width = `${rem}%`;
        fill.className = 'budget-bar-fill' + (rem <= 20 ? ' danger' : rem <= 60 ? ' warn' : '');

        const status = (eb.status || 'IDLE').toUpperCase();
        const badge = document.getElementById('budgetStatusBadge');
        badge.textContent = status;
        badge.className = `badge ${status.toLowerCase().replace(/_/g, '-')}`;
        document.getElementById('budgetMeta').textContent =
            `Burn rate: ${Number(eb.burn_rate || 0).toFixed(1)}× · SLO ${eb.slo_target_percent || 99.9}%`;
    }

    // Render Per-Endpoint Breakdown Table
    const endpoints = data.endpoints || {};
    const epKeys = Object.keys(endpoints);
    const wrap = document.getElementById('endpointBreakdownWrap');
    const body = document.getElementById('endpointBreakdownBody');
    if (epKeys.length === 0) {
        wrap.classList.add('hidden');
    } else {
        wrap.classList.remove('hidden');
        body.innerHTML = epKeys.map(ep => {
            const m = endpoints[ep];
            return `<tr>
                <td><code>${escapeHtml(ep)}</code></td>
                <td>${escapeHtml(m.sample_count || 0)}</td>
                <td>${Math.round(m.p50 || 0)} ms</td>
                <td>${Math.round(m.p95 || 0)} ms</td>
                <td><strong>${Math.round(m.p99 || 0)} ms</strong></td>
                <td>${((Number(m.error_rate) || 0) * 100).toFixed(2)}%</td>
            </tr>`;
        }).join('');
    }
}

async function refreshSlaStatus() {
    try {
        const res = await fetch(`${BASE_URL}/api/sla/status`);
        if (res.ok) renderSlaStatus(await res.json());
    } catch(e) {}
}
refreshSlaStatus();

function showSlaAlert(alert) {
    document.getElementById('alertReason').textContent = alert.reason || 'SLA limits exceeded';
    document.getElementById('alertActions').textContent =
        'Auto-remediation: ' + (alert.actions || []).join(' · ')
        + (alert.resilienceScore !== undefined ? ` · Score: ${alert.resilienceScore}/100` : '');
    document.getElementById('alertBanner').classList.remove('hidden');
    if (isRunning) {
        btnStart.disabled = false;
        btnStop.disabled = true;
        isRunning = false;
    }
    latencySlider.value = 0; latencyValue.textContent = '0 ms';
    errorSlider.value = 0; errorValue.textContent = '0%';
    refreshAllHistory();
    refreshTopology();
}

document.getElementById('alertDismiss').addEventListener('click', () => {
    document.getElementById('alertBanner').classList.add('hidden');
});

// ------------------------------------------------------------------
// Live Service Dependency Topology Map
// ------------------------------------------------------------------
async function refreshTopology() {
    try {
        const res = await fetch(`${BASE_URL}/api/topology`);
        if (!res.ok) return;
        const data = await res.json();
        const container = document.getElementById('topologyGraph');
        const nodes = data.nodes || [];
        if (nodes.length === 0) return;

        container.innerHTML = nodes.map((n, idx) => {
            const statusCls = (n.status || 'offline').toLowerCase();
            const metaEntries = Object.entries(n.meta || {})
                .map(([k, v]) => `${escapeHtml(k)}: <b>${escapeHtml(v)}</b>`)
                .join(' · ');
            const arrow = idx < nodes.length - 1 ? '<span class="topo-arrow">→</span>' : '';
            return `
                <div class="topo-node ${escapeHtml(statusCls)}">
                    <div class="topo-node-head">
                        <span class="topo-node-title">${escapeHtml(n.label)}</span>
                        <span class="badge ${escapeHtml(statusCls)}">${escapeHtml(n.status)}</span>
                    </div>
                    <div class="topo-node-meta">${metaEntries}</div>
                </div>
                ${arrow}
            `;
        }).join('');
    } catch(e) {}
}

document.getElementById('btnRefreshTopology').addEventListener('click', refreshTopology);

// ------------------------------------------------------------------
// Resilience4j Shield & Live Policy Tuner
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
        ? `${data.failureRate.toFixed(1)}%` : '0.0%';
    document.getElementById('cbFailureRate').textContent = failRate;
    document.getElementById('bhAvailable').textContent = data.bulkheadAvailableCalls ?? '—';
    document.getElementById('fallbackCountValue').textContent = data.fallbackCount ?? 0;
    document.getElementById('timeoutCountValue').textContent = data.timeoutCount ?? 0;
    document.getElementById('rateLimitedValue').textContent = data.rateLimitedCount ?? 0;

    if (data.config) {
        const c = data.config;
        document.getElementById('cfgFailRate').value = c.failureRateThreshold ?? 40;
        document.getElementById('cfgSlowMs').value = c.slowCallDurationMs ?? 500;
        document.getElementById('cfgBulkhead').value = c.maxConcurrentCalls ?? 25;
        document.getElementById('cfgRetryMax').value = c.retryMaxAttempts ?? 2;
        document.getElementById('cfgRateLimit').value = c.rateLimiterLimitForPeriod ?? 100;
        document.getElementById('cfgTimeLimit').value = c.timeLimiterTimeoutMs ?? 1500;
        document.getElementById('cfgRetryBackoff').checked = Boolean(c.retryExponentialBackoff);
        document.getElementById('cfgRateEnabled').checked = Boolean(c.rateLimiterEnabled);
        document.getElementById('cfgTimeEnabled').checked = Boolean(c.timeLimiterEnabled);
    }
}

async function refreshResilienceStatus() {
    try {
        const res = await fetch(`${BASE_URL}/api/resilience/status`);
        if (res.ok) renderResilienceStatus(await res.json());
    } catch(e) {}
}

btnToggleResilience.addEventListener('click', async () => {
    try {
        const res = await authFetch(`${BASE_URL}/api/resilience/toggle?enabled=${!resilienceEnabled}`, { method: 'POST' });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        renderResilienceStatus(await res.json());
        refreshTopology();
    } catch(e) { alert(e.message || 'Failed to toggle Resilience4j shield'); }
});

btnResetResilience.addEventListener('click', async () => {
    try {
        const res = await authFetch(`${BASE_URL}/api/resilience/reset`, { method: 'POST' });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        renderResilienceStatus(await res.json());
    } catch(e) { alert(e.message || 'Failed to reset Circuit Breaker'); }
});

btnTogglePolicyDrawer.addEventListener('click', () => {
    policyTunerDrawer.classList.toggle('hidden');
});

document.getElementById('btnApplyPolicy').addEventListener('click', async () => {
    try {
        const payload = {
            failureRateThreshold: parseFloat(document.getElementById('cfgFailRate').value) || 40,
            slowCallDurationMs: parseInt(document.getElementById('cfgSlowMs').value, 10) || 500,
            maxConcurrentCalls: parseInt(document.getElementById('cfgBulkhead').value, 10) || 25,
            retryMaxAttempts: parseInt(document.getElementById('cfgRetryMax').value, 10) || 2,
            retryExponentialBackoff: document.getElementById('cfgRetryBackoff').checked,
            rateLimiterEnabled: document.getElementById('cfgRateEnabled').checked,
            rateLimiterLimitForPeriod: parseInt(document.getElementById('cfgRateLimit').value, 10) || 100,
            timeLimiterEnabled: document.getElementById('cfgTimeEnabled').checked,
            timeLimiterTimeoutMs: parseInt(document.getElementById('cfgTimeLimit').value, 10) || 1500
        };
        const res = await authFetch(`${BASE_URL}/api/resilience/config`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        renderResilienceStatus(await res.json());
        policyTunerDrawer.classList.add('hidden');
    } catch(e) { alert(e.message || 'Failed to update Resilience4j policy'); }
});

// ------------------------------------------------------------------
// Game-Day Playbooks (Automated & A/B Compare)
// ------------------------------------------------------------------
async function loadPlaybookLibrary() {
    try {
        const res = await fetch(`${BASE_URL}/api/playbooks/library`);
        if (!res.ok) return;
        playbookLibrary = await res.json();
        playbookSelect.innerHTML = playbookLibrary.map(p =>
            `<option value="${escapeHtml(p.key)}">${escapeHtml(p.name)} (~${escapeHtml(p.estimatedSeconds)}s)</option>`
        ).join('');
        renderPlaybookDesc();
    } catch(e) {}
}

function renderPlaybookDesc() {
    const def = playbookLibrary.find(p => p.key === playbookSelect.value);
    playbookDesc.textContent = def ? `${def.description} [${def.mode} · ${def.trafficProfile}]` : '';
}

playbookSelect.addEventListener('change', renderPlaybookDesc);

function renderActivePlaybook(run) {
    if (!run || run.status !== 'RUNNING') {
        activePlaybookBox.classList.add('hidden');
        activePlaybookRunId = null;
        return;
    }
    activePlaybookRunId = run.id;
    document.getElementById('activePlaybookName').textContent = run.name;
    document.getElementById('activePlaybookStage').textContent = run.currentStage || 'Running...';
    activePlaybookBox.classList.remove('hidden');
}

btnLaunchPlaybook.addEventListener('click', async () => {
    const playbookKey = playbookSelect.value;
    if (!playbookKey) return;
    try {
        const res = await authFetch(`${BASE_URL}/api/playbooks/run`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ playbookKey })
        });
        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            throw new Error(err.detail || `HTTP ${res.status}`);
        }
        const run = await res.json();
        renderActivePlaybook(run);
        refreshPlaybooks();
    } catch(e) { alert(e.message || 'Failed to launch playbook'); }
});

btnStopPlaybook.addEventListener('click', async () => {
    if (!activePlaybookRunId) return;
    try {
        await authFetch(`${BASE_URL}/api/playbooks/runs/${activePlaybookRunId}/stop`, { method: 'POST' });
        activePlaybookBox.classList.add('hidden');
        activePlaybookRunId = null;
        refreshPlaybooks();
    } catch(e) { alert(e.message || 'Failed to stop playbook'); }
});

// ------------------------------------------------------------------
// Load Test Controls & A/B Run Compare
// ------------------------------------------------------------------
btnStart.addEventListener('click', async () => {
    try {
        const sla = updateSlaLimits();
        const name = (document.getElementById('testNameInput').value || '').trim() || 'UI Triggered Test';
        const trafficProfile = document.getElementById('trafficProfileSelect').value || 'CONSTANT';
        const targetUsers = Math.max(1, parseInt(document.getElementById('targetUsersInput').value, 10) || 50);
        const spawnRate = Math.max(1, parseInt(document.getElementById('spawnRateInput').value, 10) || 10);

        const res = await authFetch(`${BASE_URL}/api/tests/start`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                name,
                trafficProfile,
                targetUsers,
                spawnRate,
                slaMaxP99Latency: sla.p99,
                slaMaxErrorRate: sla.err,
                sloTargetPercent: sla.slo,
                warmupSeconds: sla.warmup,
                consecutiveBreachesRequired: sla.consecutive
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
        document.getElementById('activeProfileLabel').textContent = trafficProfile;
        document.getElementById('alertBanner').classList.add('hidden');

        metricsChart.data.labels = [];
        metricsChart.data.datasets[0].data = [];
        metricsChart.data.datasets[1].data = [];
        metricsChart.update();

        testsPage = 0;
        refreshAllHistory();
    } catch(e) {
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
    } catch(e) { alert(e.message || 'Failed to stop test'); }
});

document.getElementById('btnCompareRuns').addEventListener('click', async () => {
    const runA = document.getElementById('compareRunA').value;
    const runB = document.getElementById('compareRunB').value;
    if (!runA || !runB) { alert('Select two historical runs to compare.'); return; }
    try {
        const res = await fetch(`${BASE_URL}/api/tests/compare?runA=${encodeURIComponent(runA)}&runB=${encodeURIComponent(runB)}`);
        if (!res.ok) throw new Error('Unable to compare selected runs');
        const data = await res.json();
        const d = data.deltas || {};
        const banner = document.getElementById('compareResultBanner');
        banner.classList.remove('hidden');
        banner.innerHTML = `
            <strong>A/B Delta (#${escapeHtml(runA)} → #${escapeHtml(runB)}):</strong>
            <span>p99: <b>${d.p99DeltaMs >= 0 ? '+' : ''}${escapeHtml(d.p99DeltaMs)} ms (${escapeHtml(d.p99DeltaPercent)}%)</b></span>
            <span>Errors: <b>${d.errorRateDeltaPercentPoints >= 0 ? '+' : ''}${escapeHtml(d.errorRateDeltaPercentPoints)} pp</b></span>
            <span>Score: <b>${d.scoreDelta >= 0 ? '+' : ''}${escapeHtml(d.scoreDelta)} pts</b></span>
        `;
    } catch(e) { alert(e.message); }
});

// ------------------------------------------------------------------
// RBAC-Proxied Quick Sliders (closes direct :8081 bypass)
// ------------------------------------------------------------------
latencySlider.addEventListener('input', (e) => { latencyValue.textContent = `${e.target.value} ms`; });
latencySlider.addEventListener('change', async (e) => {
    try {
        await authFetch(`${BASE_URL}/api/chaos/quick/delay?ms=${e.target.value}`, { method: 'POST' });
        refreshTopology();
    } catch(err) {
        alert(err.message || 'Sign in as ENGINEER to use Quick Sliders');
        latencySlider.value = 0; latencyValue.textContent = '0 ms';
    }
});

errorSlider.addEventListener('input', (e) => { errorValue.textContent = `${e.target.value}%`; });
errorSlider.addEventListener('change', async (e) => {
    try {
        await authFetch(`${BASE_URL}/api/chaos/quick/errors?ratePercent=${e.target.value}`, { method: 'POST' });
        refreshTopology();
    } catch(err) {
        alert(err.message || 'Sign in as ENGINEER to use Quick Sliders');
        errorSlider.value = 0; errorValue.textContent = '0%';
    }
});

// ------------------------------------------------------------------
// Multi-Service Chaos Game-Day Library & Toxiproxy Network Chaos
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
    } catch(e) {}
}

function renderChaosTypeFields() {
    const type = chaosTypeSelect.value;
    const def = chaosLibrary[type];
    if (!def) { chaosTypeDesc.textContent = ''; chaosIntensityInputs.innerHTML = ''; return; }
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
    const targetService = chaosTargetSelect.value || 'target-api';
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
                name: `${chaosLibrary[type]?.name || type} (${targetService}/${scope})`,
                type,
                scope,
                targetService,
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
        refreshTopology();
    } catch(e) { alert(e.message || "Failed to launch chaos experiment."); }
});

btnPanicRollback.addEventListener('click', async () => {
    try {
        await authFetch(`${BASE_URL}/api/chaos/experiments/rollback-all`, { method: 'POST' });
        latencySlider.value = 0; latencyValue.textContent = '0 ms';
        errorSlider.value = 0; errorValue.textContent = '0%';
        await refreshAllHistory();
        refreshToxiproxy();
        refreshTopology();
    } catch(e) { alert(e.message || 'Panic rollback failed'); }
});

async function stopChaosExperiment(id) {
    try {
        await authFetch(`${BASE_URL}/api/chaos/experiments/${id}/stop`, { method: 'POST' });
        await refreshAllHistory();
        refreshTopology();
    } catch(e) { alert(e.message || 'Failed to stop experiment'); }
}

// Toxiproxy TCP Controls
async function refreshToxiproxy() {
    try {
        const res = await fetch(`${BASE_URL}/api/chaos/network/toxics`);
        if (!res.ok) return;
        const data = await res.json();
        const badge = document.getElementById('toxiproxyBadge');
        badge.textContent = data.available ? 'ONLINE' : 'OFFLINE';
        badge.className = data.available ? 'badge completed' : 'badge secondary';
        const toxics = data.toxics || [];
        document.getElementById('activeToxicsList').textContent = toxics.length === 0
            ? (data.available ? 'No active TCP toxics.' : 'Start stack via Docker Compose to enable Toxiproxy.')
            : 'Active toxics: ' + toxics.map(t => `${t.type} (${t.name})`).join(', ');
    } catch(e) {}
}

document.querySelectorAll('.toxic-btn').forEach(btn => {
    btn.addEventListener('click', async () => {
        try {
            const res = await authFetch(`${BASE_URL}/api/chaos/network/toxics`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ type: btn.dataset.toxic, stream: 'downstream', toxicity: 1.0 })
            });
            if (!res.ok) throw new Error('Toxiproxy unreachable');
            refreshToxiproxy();
            refreshTopology();
        } catch(e) { alert(e.message || 'Failed to inject TCP toxic'); }
    });
});

document.getElementById('btnClearToxics').addEventListener('click', async () => {
    try {
        await authFetch(`${BASE_URL}/api/chaos/experiments/rollback-all`, { method: 'POST' });
        refreshToxiproxy();
        refreshTopology();
    } catch(e) { alert(e.message || 'Failed to clear TCP toxics'); }
});

// ------------------------------------------------------------------
// History Tables, Pagination & Post-Mortem Downloads
// ------------------------------------------------------------------
function statusBadge(status) {
    const s = (status || 'UNKNOWN').toUpperCase();
    const cls = s.toLowerCase().replace(/_/g, '-');
    return `<span class="badge ${escapeHtml(cls)}">${escapeHtml(s)}</span>`;
}

function formatDuration(startedAt, endedAt) {
    if (!startedAt) return '—';
    const end = endedAt || Date.now();
    return `${Math.max(0, Math.round((end - startedAt) / 1000))}s`;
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
                    <span>${escapeHtml(exp.targetService || 'target-api')} · ${escapeHtml(exp.scope)} · ${remaining}s left</span>
                </div>
                <button class="btn danger compact stop-chaos-btn" data-id="${escapeHtml(exp.id)}">Stop</button>
            </div>
        `;
    }).join('');
    activeChaosList.querySelectorAll('.stop-chaos-btn').forEach(btn => {
        btn.addEventListener('click', () => stopChaosExperiment(btn.dataset.id));
    });
}

function populateCompareDropdowns(tests) {
    const opts = '<option value="">Select run...</option>' + tests.map(t =>
        `<option value="${escapeHtml(t.id)}">#${escapeHtml(t.id)} ${escapeHtml(t.name || '')} (${t.resilienceEnabled ? 'ON' : 'OFF'})</option>`
    ).join('');
    const selA = document.getElementById('compareRunA');
    const selB = document.getElementById('compareRunB');
    const prevA = selA.value;
    const prevB = selB.value;
    selA.innerHTML = opts;
    selB.innerHTML = opts;
    if (prevA) selA.value = prevA;
    if (prevB) selB.value = prevB;
}

function renderLoadTestsTable(tests) {
    const body = document.getElementById('loadTestsBody');
    populateCompareDropdowns(tests || []);
    if (!tests || tests.length === 0) {
        body.innerHTML = '<tr><td colspan="10" class="empty-row">No load tests recorded yet.</td></tr>';
        return;
    }
    body.innerHTML = tests.map(t => `
        <tr>
            <td>#${escapeHtml(t.id)}</td>
            <td>${escapeHtml(t.name || 'Unnamed')}</td>
            <td><code>${escapeHtml(t.trafficProfile || 'CONSTANT')}</code></td>
            <td>${escapeHtml(t.targetUsers)} / ${escapeHtml(t.spawnRate)}s</td>
            <td>${t.resilienceEnabled ? '<span class="badge completed">ON</span>' : '<span class="badge secondary">OFF</span>'}</td>
            <td><strong>${t.resilienceScore !== null && t.resilienceScore !== undefined ? `${escapeHtml(t.resilienceScore)}/100` : '—'}</strong></td>
            <td>${statusBadge(t.status)}</td>
            <td>${escapeHtml(t.triggeredBy || 'system')}</td>
            <td>${formatDuration(t.startedAt, t.endedAt)}</td>
            <td><a class="doc-link" href="${BASE_URL}/api/reports/postmortem/${escapeHtml(t.id)}" target="_blank">.md ↗</a></td>
        </tr>
    `).join('');
}

function renderChaosHistoryTable(experiments) {
    const body = document.getElementById('chaosHistoryBody');
    if (!experiments || experiments.length === 0) {
        body.innerHTML = '<tr><td colspan="10" class="empty-row">No chaos experiments recorded yet.</td></tr>';
        return;
    }
    body.innerHTML = experiments.map(e => `
        <tr>
            <td>#${escapeHtml(e.id)}</td>
            <td>${escapeHtml(e.name || e.type)}</td>
            <td><code>${escapeHtml(e.targetService || 'target-api')}</code></td>
            <td><code>${escapeHtml(e.type)}</code></td>
            <td>${escapeHtml(e.scope)}</td>
            <td>${escapeHtml(e.durationSeconds)}s</td>
            <td>${statusBadge(e.status)}</td>
            <td>${formatSnapDelta(e.metricsBeforeJson, e.metricsAfterJson)}</td>
            <td>${escapeHtml(e.triggeredBy || 'system')}</td>
            <td>${escapeHtml(e.note || '—')}</td>
        </tr>
    `).join('');
}

function renderPlaybooksTable(runs) {
    const body = document.getElementById('playbooksBody');
    if (!runs || runs.length === 0) {
        body.innerHTML = '<tr><td colspan="8" class="empty-row">No playbook runs recorded yet.</td></tr>';
        return;
    }
    const active = runs.find(r => r.status === 'RUNNING');
    renderActivePlaybook(active || null);
    body.innerHTML = runs.map(r => `
        <tr>
            <td>#${escapeHtml(r.id)}</td>
            <td>${escapeHtml(r.name)}</td>
            <td><code>${escapeHtml(r.mode)}</code></td>
            <td>${statusBadge(r.status)}</td>
            <td>${escapeHtml(r.currentStage || '—')}</td>
            <td><strong>${r.resilienceScore !== null && r.resilienceScore !== undefined ? `${escapeHtml(r.resilienceScore)}/100` : '—'}</strong></td>
            <td>${escapeHtml(r.triggeredBy || 'system')}</td>
            <td>${escapeHtml(r.summary || '—')}</td>
        </tr>
    `).join('');
}

function renderAlertsTable(deliveries) {
    const body = document.getElementById('alertsBody');
    if (!deliveries || deliveries.length === 0) {
        body.innerHTML = '<tr><td colspan="8" class="empty-row">No webhook deliveries recorded yet.</td></tr>';
        return;
    }
    body.innerHTML = deliveries.map(d => `
        <tr>
            <td>#${escapeHtml(d.id)}</td>
            <td><code>${escapeHtml(d.eventType)}</code></td>
            <td>${d.testId ? '#' + escapeHtml(d.testId) : '—'}</td>
            <td><code>${escapeHtml(d.provider || 'NONE')}</code></td>
            <td>${statusBadge(d.status)}</td>
            <td>${escapeHtml(d.attempts)}</td>
            <td>${escapeHtml(d.httpStatus || '—')}</td>
            <td>${escapeHtml(d.errorMessage || d.payloadPreview || '—')}</td>
        </tr>
    `).join('');
}

function updatePaginationControls() {
    document.getElementById('testsPageInfo').textContent = `Page ${testsPage + 1} of ${Math.max(1, testsTotalPages)}`;
    document.getElementById('btnTestsPrev').disabled = testsPage <= 0;
    document.getElementById('btnTestsNext').disabled = testsPage + 1 >= testsTotalPages;

    document.getElementById('chaosPageInfo').textContent = `Page ${chaosPage + 1} of ${Math.max(1, chaosTotalPages)}`;
    document.getElementById('btnChaosPrev').disabled = chaosPage <= 0;
    document.getElementById('btnChaosNext').disabled = chaosPage + 1 >= chaosTotalPages;
}

async function refreshPlaybooks() {
    try {
        const res = await fetch(`${BASE_URL}/api/playbooks/runs`);
        if (res.ok) {
            playbookRunsCache = await res.json();
            renderPlaybooksTable(playbookRunsCache);
        }
    } catch(e) {}
}

async function refreshAlertDeliveries() {
    try {
        const res = await fetch(`${BASE_URL}/api/alerts/deliveries`);
        if (res.ok) {
            alertDeliveriesCache = await res.json();
            renderAlertsTable(alertDeliveriesCache);
        }
    } catch(e) {}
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
        refreshPlaybooks();
        refreshAlertDeliveries();
    } catch(e) {}
}

document.getElementById('btnTestsPrev').addEventListener('click', () => { if (testsPage > 0) { testsPage--; refreshAllHistory(); } });
document.getElementById('btnTestsNext').addEventListener('click', () => { if (testsPage + 1 < testsTotalPages) { testsPage++; refreshAllHistory(); } });
document.getElementById('btnChaosPrev').addEventListener('click', () => { if (chaosPage > 0) { chaosPage--; refreshAllHistory(); } });
document.getElementById('btnChaosNext').addEventListener('click', () => { if (chaosPage + 1 < chaosTotalPages) { chaosPage++; refreshAllHistory(); } });

setInterval(() => {
    const hasRunningChaos = chaosExperimentsCache.some(e => e.status === 'RUNNING');
    if (hasRunningChaos) {
        renderActiveChaos(chaosExperimentsCache);
        refreshAllHistory();
    }
    if (isRunning || hasRunningChaos || activePlaybookRunId) {
        refreshResilienceStatus();
        refreshTopology();
    }
}, 4000);

// History tabs (4 tabs)
const tabMap = [
    { btn: 'tabLoadTests', view: 'loadTestsView' },
    { btn: 'tabChaosHistory', view: 'chaosHistoryView' },
    { btn: 'tabPlaybooks', view: 'playbooksView' },
    { btn: 'tabAlerts', view: 'alertsView' }
];
tabMap.forEach(({ btn, view }) => {
    document.getElementById(btn).addEventListener('click', () => {
        tabMap.forEach(item => {
            document.getElementById(item.btn).classList.toggle('active', item.btn === btn);
            document.getElementById(item.view).classList.toggle('hidden', item.view !== view);
        });
    });
});

document.getElementById('btnRefreshHistory').addEventListener('click', () => {
    refreshAllHistory();
    refreshResilienceStatus();
    refreshTopology();
    refreshToxiproxy();
});

document.getElementById('btnExportPostMortem').addEventListener('click', () => {
    window.open(`${BASE_URL}/api/reports/postmortem/latest`, '_blank');
});

document.getElementById('btnExportReport').addEventListener('click', () => {
    const report = {
        exportedAt: new Date().toISOString(),
        currentSla: latestSlaData,
        loadTests: loadTestsCache,
        chaosExperiments: chaosExperimentsCache,
        playbookRuns: playbookRunsCache,
        alertDeliveries: alertDeliveriesCache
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
loadPlaybookLibrary();
refreshAllHistory();
refreshResilienceStatus();
refreshTopology();
refreshToxiproxy();
