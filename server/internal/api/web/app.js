"use strict";

const element = id => document.getElementById(id);
const numberFormatter = new Intl.NumberFormat("ru-RU");
const dateFormatter = new Intl.DateTimeFormat("ru-RU", { dateStyle: "medium", timeStyle: "medium" });
let accessToken = sessionStorage.getItem("musifyAccessToken");
let refreshToken = sessionStorage.getItem("musifyRefreshToken");
let currentScan = null;
let toastTimer = null;
let refreshPromise = null;

function saveTokens(tokens) {
    accessToken = tokens.accessToken;
    refreshToken = tokens.refreshToken;
    sessionStorage.setItem("musifyAccessToken", accessToken);
    sessionStorage.setItem("musifyRefreshToken", refreshToken);
}

function clearTokens() {
    accessToken = null;
    refreshToken = null;
    sessionStorage.removeItem("musifyAccessToken");
    sessionStorage.removeItem("musifyRefreshToken");
}

function showLogin(message) {
    element("dashboard-view").hidden = true;
    element("login-view").hidden = false;
    element("login-error").hidden = !message;
    element("login-error").textContent = message || "";
    element("password").value = "";
}

function showDashboard() {
    element("login-view").hidden = true;
    element("dashboard-view").hidden = false;
}

function showToast(message) {
    const toast = element("toast");
    toast.textContent = message;
    toast.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toast.hidden = true; }, 4500);
}

async function refreshSession() {
    if (!refreshToken) return false;
    if (refreshPromise) return refreshPromise;
    refreshPromise = (async () => {
        const response = await fetch("/v1/auth/refresh", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ refreshToken })
        });
        if (!response.ok) {
            clearTokens();
            return false;
        }
        saveTokens(await response.json());
        return true;
    })();
    try {
        return await refreshPromise;
    } finally {
        refreshPromise = null;
    }
}

async function request(path, options = {}) {
    const send = () => fetch(path, {
        ...options,
        headers: {
            ...(options.body ? { "Content-Type": "application/json" } : {}),
            ...(accessToken ? { "Authorization": `Bearer ${accessToken}` } : {}),
            ...options.headers
        }
    });
    let response = await send();
    if (response.status === 401) {
        if (!await refreshSession()) {
            showLogin("Сессия истекла. Войдите снова.");
            throw new Error("Сессия истекла");
        }
        response = await send();
    }
    if (!response.ok) {
        let message = `Ошибка запроса (${response.status})`;
        try {
            const body = await response.json();
            if (body.error) message = body.error;
        } catch {}
        throw new Error(message);
    }
    return response.status === 204 ? null : response.json();
}

function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes < 0) return "—";
    if (bytes < 1024) return `${bytes} Б`;
    const units = ["КБ", "МБ", "ГБ", "ТБ"];
    let value = bytes;
    let unit = -1;
    do {
        value /= 1024;
        unit += 1;
    } while (value >= 1024 && unit < units.length - 1);
    return `${value.toLocaleString("ru-RU", { maximumFractionDigits: 1 })} ${units[unit]}`;
}

function formatCollectionDuration(milliseconds) {
    const minutes = Math.floor(milliseconds / 60000);
    const hours = Math.floor(minutes / 60);
    const days = Math.floor(hours / 24);
    if (days > 0) return `${days} д ${hours % 24} ч`;
    if (hours > 0) return `${hours} ч ${minutes % 60} мин`;
    return `${minutes} мин`;
}

function formatDate(value) {
    return value ? dateFormatter.format(new Date(value)) : "—";
}

function formatElapsed(milliseconds) {
    const seconds = Math.max(0, Math.floor(milliseconds / 1000));
    const hours = Math.floor(seconds / 3600);
    const minutes = Math.floor((seconds % 3600) / 60);
    const remainder = seconds % 60;
    return hours > 0
        ? `${hours}:${String(minutes).padStart(2, "0")}:${String(remainder).padStart(2, "0")}`
        : `${String(minutes).padStart(2, "0")}:${String(remainder).padStart(2, "0")}`;
}

function elapsedMilliseconds() {
    if (!currentScan) return 0;
    if (currentScan.running && currentScan.startedAt) {
        return Date.now() - new Date(currentScan.startedAt).getTime();
    }
    return currentScan.durationMs || 0;
}

function renderStorage(stats) {
    element("directory").textContent = stats.directory;
    element("track-count").textContent = numberFormatter.format(stats.trackCount);
    element("total-size").textContent = formatBytes(stats.totalBytes);
    element("artist-count").textContent = numberFormatter.format(stats.artistCount);
    element("album-count").textContent = numberFormatter.format(stats.albumCount);
    element("total-duration").textContent = formatCollectionDuration(stats.totalDurationMs);
    element("generation").textContent = `#${stats.generation}`;

    const artistsBody = element("artists-body");
    artistsBody.replaceChildren();
    if (!stats.artists.length) {
        const row = document.createElement("tr");
        const cell = document.createElement("td");
        cell.colSpan = 4;
        cell.className = "empty-row";
        cell.textContent = "Коллекция пуста";
        row.append(cell);
        artistsBody.append(row);
    } else {
        for (const artist of stats.artists) {
            const row = document.createElement("tr");
            for (const value of [artist.name, numberFormatter.format(artist.trackCount), numberFormatter.format(artist.albumCount), formatBytes(artist.totalBytes)]) {
                const cell = document.createElement("td");
                cell.textContent = value;
                row.append(cell);
            }
            artistsBody.append(row);
        }
    }

    const body = element("formats-body");
    body.replaceChildren();
    if (!stats.formats.length) {
        const row = document.createElement("tr");
        const cell = document.createElement("td");
        cell.colSpan = 3;
        cell.className = "empty-row";
        cell.textContent = "Коллекция пуста";
        row.append(cell);
        body.append(row);
        return;
    }
    for (const format of stats.formats) {
        const row = document.createElement("tr");
        for (const value of [format.format.toUpperCase(), numberFormatter.format(format.trackCount), formatBytes(format.totalBytes)]) {
            const cell = document.createElement("td");
            cell.textContent = value;
            row.append(cell);
        }
        body.append(row);
    }
}

function renderScan() {
    if (!currentScan) return;
    const badge = element("scan-badge");
    badge.className = "badge";
    if (currentScan.running) {
        badge.textContent = "Выполняется";
        badge.classList.add("running");
    } else if (currentScan.error) {
        badge.textContent = "Ошибка";
        badge.classList.add("error");
    } else {
        badge.textContent = currentScan.finishedAt ? "Готово" : "Ожидание";
    }

    element("scan-started").textContent = formatDate(currentScan.startedAt);
    element("scan-finished").textContent = formatDate(currentScan.finishedAt);
    element("scan-processed").textContent = currentScan.startedAt
        ? numberFormatter.format(currentScan.processedTracks)
        : "—";
    element("scan-duration").textContent = currentScan.startedAt ? formatElapsed(elapsedMilliseconds()) : "—";
    element("scan-error").hidden = !currentScan.error;
    element("scan-error").textContent = currentScan.error || "";
    element("scan-button").disabled = currentScan.running;
    element("scan-button").textContent = currentScan.running ? "Сканирование…" : "Запустить сканирование";

    element("scan-progress-wrap").hidden = !currentScan.running;
    const progress = element("scan-progress");
    if (currentScan.existingTracks > 0) {
        progress.max = currentScan.existingTracks;
        progress.value = Math.min(currentScan.processedTracks, currentScan.existingTracks);
        element("scan-progress-text").textContent = `${numberFormatter.format(currentScan.processedTracks)} из примерно ${numberFormatter.format(currentScan.existingTracks)} треков`;
    } else {
        progress.removeAttribute("max");
        progress.removeAttribute("value");
        element("scan-progress-text").textContent = `Обработано: ${numberFormatter.format(currentScan.processedTracks)}`;
    }
}

async function loadStorage() {
    renderStorage(await request("/v1/storage"));
}

async function loadStatus() {
    const wasRunning = currentScan?.running === true;
    currentScan = await request("/v1/sync/status");
    renderScan();
    if (wasRunning && !currentScan.running) {
        await loadStorage();
        showToast(currentScan.error ? "Сканирование завершилось с ошибкой" : `Каталог обновлён: поколение #${currentScan.lastGeneration}`);
    }
}

async function loadAll() {
    await Promise.all([loadStorage(), loadStatus()]);
}

document.querySelectorAll("[data-breakdown]").forEach(button => {
    button.addEventListener("click", () => {
        for (const name of ["artists", "formats"]) {
            const selected = name === button.dataset.breakdown;
            element(`${name}-breakdown`).hidden = !selected;
            const tab = document.querySelector(`[data-breakdown="${name}"]`);
            tab.classList.toggle("active", selected);
            tab.setAttribute("aria-selected", String(selected));
        }
    });
});

element("login-form").addEventListener("submit", async event => {
    event.preventDefault();
    const button = element("login-button");
    button.disabled = true;
    button.textContent = "Вход…";
    element("login-error").hidden = true;
    try {
        const response = await fetch("/v1/auth/login", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ username: element("username").value.trim(), password: element("password").value })
        });
        if (!response.ok) {
            throw new Error(response.status === 401 ? "Неверное имя пользователя или пароль" : "Не удалось войти. Попробуйте позже.");
        }
        saveTokens(await response.json());
        showDashboard();
        await loadAll();
    } catch (error) {
        element("login-error").textContent = error.message;
        element("login-error").hidden = false;
    } finally {
        button.disabled = false;
        button.textContent = "Войти";
    }
});

element("scan-button").addEventListener("click", async () => {
    element("scan-button").disabled = true;
    try {
        currentScan = await request("/v1/sync/rescan", { method: "POST" });
        renderScan();
        showToast(currentScan.running ? "Сканирование запущено" : "Сканирование уже выполняется");
    } catch (error) {
        showToast(error.message);
        element("scan-button").disabled = false;
    }
});

element("refresh-button").addEventListener("click", async () => {
    element("refresh-button").disabled = true;
    try {
        await loadAll();
        showToast("Данные обновлены");
    } catch (error) {
        showToast(error.message);
    } finally {
        element("refresh-button").disabled = false;
    }
});

element("logout-button").addEventListener("click", async () => {
    try {
        await request("/v1/auth/logout", { method: "POST" });
    } catch {}
    clearTokens();
    currentScan = null;
    showLogin();
});

if (accessToken || refreshToken) {
    showDashboard();
    loadAll().catch(error => {
        if (accessToken || refreshToken) showToast(error.message);
    });
} else {
    showLogin();
}

setInterval(() => {
    if (!element("dashboard-view").hidden) loadStatus().catch(() => {});
}, 2000);
setInterval(() => {
    if (currentScan?.running && !element("dashboard-view").hidden) {
        element("scan-duration").textContent = formatElapsed(elapsedMilliseconds());
    }
}, 1000);
