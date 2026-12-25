"use strict";

const element = id => document.getElementById(id);
const numberFormatter = new Intl.NumberFormat("ru-RU");
const dateFormatter = new Intl.DateTimeFormat("ru-RU", { dateStyle: "medium", timeStyle: "medium" });
let accessToken = sessionStorage.getItem("musifyAccessToken");
let refreshToken = sessionStorage.getItem("musifyRefreshToken");
let currentScan = null;
let toastTimer = null;
let refreshPromise = null;
let albums = [];
let albumsSignature = "";
let albumCoverObserver = null;
const albumCoverUrls = new Map();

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

async function requestRaw(path, options = {}) {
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
    return response;
}

async function request(path, options = {}) {
    const response = await requestRaw(path, options);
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
        cell.colSpan = 5;
        cell.className = "empty-row";
        cell.textContent = "Коллекция пуста";
        row.append(cell);
        artistsBody.append(row);
    } else {
        for (const artist of stats.artists) {
            const row = document.createElement("tr");
            const nameCell = document.createElement("td");
            nameCell.textContent = artist.name;
            row.append(nameCell);
            const directoriesCell = document.createElement("td");
            const directories = document.createElement("ul");
            directories.className = "directory-list";
            for (const directory of artist.directories) {
                const item = document.createElement("li");
                item.textContent = directory;
                directories.append(item);
            }
            directoriesCell.append(directories);
            row.append(directoriesCell);
            for (const value of [numberFormatter.format(artist.trackCount), numberFormatter.format(artist.albumCount), formatBytes(artist.totalBytes)]) {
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
        await Promise.all([loadStorage(), loadAlbums()]);
        showToast(currentScan.error ? "Сканирование завершилось с ошибкой" : `Каталог обновлён: поколение #${currentScan.lastGeneration}`);
    }
}

function renderCovers(stats) {
    element("covers-total").textContent = numberFormatter.format(stats.coversTotal);
    element("covers-embedded").textContent = numberFormatter.format(stats.embedded);
    element("covers-external").textContent = numberFormatter.format(stats.external);
    element("covers-generated").textContent = numberFormatter.format(stats.generated);
    element("covers-pending").textContent = numberFormatter.format(stats.pending);
    element("covers-review").textContent = numberFormatter.format(stats.review);
    element("covers-failed").textContent = numberFormatter.format(stats.failed);
    element("cover-current").hidden = !stats.currentAlbum;
    element("cover-current").textContent = stats.currentAlbum ? `Поиск: ${stats.currentAlbum}` : "";
    element("cover-retry-button").disabled = stats.pending > 0;
}

async function loadCovers() {
    renderCovers(await request("/v1/covers/status"));
}

async function loadAlbumCover(image, placeholder) {
    const coverId = image.dataset.coverId;
    if (!coverId || image.dataset.loading) return;
    image.dataset.loading = "true";
    try {
        let url = albumCoverUrls.get(coverId);
        if (!url) {
            const response = await requestRaw(`/v1/covers/${encodeURIComponent(coverId)}`);
            url = URL.createObjectURL(await response.blob());
            albumCoverUrls.set(coverId, url);
        }
        image.addEventListener("load", () => { placeholder.hidden = true; }, { once: true });
        image.src = url;
        image.hidden = false;
    } catch {
        image.dataset.loading = "";
    }
}

function renderAlbums() {
    const query = element("album-search").value.trim().toLocaleLowerCase("ru-RU");
    const filtered = albums.filter(album => `${album.artist} ${album.title}`.toLocaleLowerCase("ru-RU").includes(query));
    element("albums-count").textContent = query
        ? `${numberFormatter.format(filtered.length)} из ${numberFormatter.format(albums.length)}`
        : numberFormatter.format(albums.length);
    element("albums-empty").hidden = filtered.length > 0;
    const grid = element("albums-grid");
    grid.replaceChildren();
    albumCoverObserver?.disconnect();
    albumCoverObserver = "IntersectionObserver" in window ? new IntersectionObserver(entries => {
        for (const entry of entries) {
            if (!entry.isIntersecting) continue;
            albumCoverObserver.unobserve(entry.target);
            const image = entry.target.querySelector("img[data-cover-id]");
            if (image) loadAlbumCover(image, entry.target.querySelector("span"));
        }
    }, { rootMargin: "300px 0px" }) : null;

    for (const album of filtered) {
        const card = document.createElement("article");
        card.className = "album-card";
        const art = document.createElement("div");
        art.className = "album-art";
        const placeholder = document.createElement("span");
        placeholder.textContent = album.title.trim().charAt(0).toLocaleUpperCase("ru-RU") || "—";
        art.append(placeholder);
        if (album.coverId) {
            const image = document.createElement("img");
            image.dataset.coverId = album.coverId;
            image.alt = `Обложка альбома ${album.title}`;
            image.hidden = true;
            art.append(image);
            if (albumCoverObserver) albumCoverObserver.observe(art);
            else loadAlbumCover(image, placeholder);
        }
        const title = document.createElement("p");
        title.className = "album-title";
        title.textContent = album.title;
        title.title = album.title;
        const artist = document.createElement("p");
        artist.className = "album-artist";
        artist.textContent = album.artist;
        artist.title = album.artist;
        const tracks = document.createElement("p");
        tracks.className = "album-tracks";
        tracks.textContent = `${numberFormatter.format(album.trackCount)} треков`;
        card.append(art, title, artist, tracks);
        grid.append(card);
    }
}

async function loadAlbums() {
    const result = await request("/v1/library/albums");
    const signature = JSON.stringify(result.map(album => [album.id, album.coverId, album.trackCount]));
    albums = result;
    if (signature === albumsSignature) return;
    albumsSignature = signature;
    renderAlbums();
}

async function loadAll() {
    await Promise.all([loadStorage(), loadStatus(), loadCovers(), loadAlbums()]);
}

element("album-search").addEventListener("input", renderAlbums);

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

element("cover-retry-button").addEventListener("click", async () => {
    element("cover-retry-button").disabled = true;
    try {
        renderCovers(await request("/v1/covers/retry", { method: "POST" }));
        showToast("Повторный поиск обложек запущен");
    } catch (error) {
        showToast(error.message);
        element("cover-retry-button").disabled = false;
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
    albumCoverObserver?.disconnect();
    for (const url of albumCoverUrls.values()) URL.revokeObjectURL(url);
    albumCoverUrls.clear();
    albumsSignature = "";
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
    if (!element("dashboard-view").hidden) {
        loadStatus().catch(() => {});
        loadCovers().catch(() => {});
    }
}, 2000);
setInterval(() => {
    if (!element("dashboard-view").hidden) loadAlbums().catch(() => {});
}, 30000);
setInterval(() => {
    if (currentScan?.running && !element("dashboard-view").hidden) {
        element("scan-duration").textContent = formatElapsed(elapsedMilliseconds());
    }
}, 1000);
