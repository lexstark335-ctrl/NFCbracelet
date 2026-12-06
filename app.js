"use strict";

const START_DATE = { year: 2026, month: 3, day: 18 };
const DAY_MS = 24 * 60 * 60 * 1000;

const beijingClock = new Intl.DateTimeFormat("en-GB", {
  timeZone: "Asia/Shanghai",
  calendar: "gregory",
  numberingSystem: "latn",
  year: "numeric",
  month: "numeric",
  day: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});
const weekday = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "UTC",
  weekday: "long",
});

function beijingParts(instant) {
  const parts = {};
  for (const part of beijingClock.formatToParts(instant)) parts[part.type] = part.value;
  return {
    year: Number(parts.year),
    month: Number(parts.month),
    day: Number(parts.day),
    hour: Number(parts.hour) % 24,
    minute: Number(parts.minute),
    second: Number(parts.second),
  };
}

// Map calendar dates to UTC midnights to subtract whole calendar days.
function calendarDay({ year, month, day }) {
  return Date.UTC(year, month - 1, day);
}

function dateSummary(today) {
  const todayDay = calendarDay(today);
  const startDay = calendarDay(START_DATE);
  let anniversaryYear = Math.max(today.year, START_DATE.year + 1);
  let anniversaryDay = calendarDay(Object.assign({}, START_DATE, { year: anniversaryYear }));

  if (anniversaryDay < todayDay) {
    anniversaryYear += 1;
    anniversaryDay = calendarDay(Object.assign({}, START_DATE, { year: anniversaryYear }));
  }

  return {
    todayDay,
    startDay,
    daysSinceStart: (todayDay - startDay) / DAY_MS,
    anniversaryDay,
    anniversaryNumber: anniversaryYear - START_DATE.year,
    daysUntilAnniversary: (anniversaryDay - todayDay) / DAY_MS,
  };
}

function showCalendarDate(element, day) {
  const date = new Date(day);
  const year = date.getUTCFullYear();
  const month = date.getUTCMonth() + 1;
  element.dateTime = date.toISOString().slice(0, 10);
  element.textContent = `${year}年${month}月${date.getUTCDate()}日 · ${weekday.format(date)}`;
}

function msUntilBeijingMidnight(instant, today) {
  const secondsSinceMidnight = (today.hour * 60 + today.minute) * 60 + today.second;
  return DAY_MS - secondsSinceMidnight * 1000 - instant.getUTCMilliseconds();
}

const dateButton = document.querySelector("#date-button");
const dates = document.querySelector("#dates");
const dayPrefix = document.querySelector("#day-prefix");
const dayNumber = document.querySelector("#day-number");
const startDate = document.querySelector("#start-date");
const todayDate = document.querySelector("#today-date");
const anniversaryLabel = document.querySelector("#anniversary-label");
const anniversaryDate = document.querySelector("#anniversary-date");
const anniversaryStatus = document.querySelector("#anniversary-status");

function initPhotoGallery() {
  const track = document.querySelector("#photo-track");
  const slides = Array.from(track.children);
  const controls = document.querySelector("#photo-controls");
  const previous = document.querySelector("#photo-prev");
  const next = document.querySelector("#photo-next");
  const position = document.querySelector("#photo-position");

  for (const slide of slides) {
    const photo = slide.querySelector("img");
    function showPlaceholder() {
      const message = document.createElement("p");
      message.className = "photo-placeholder";
      message.textContent = "这张合照暂时无法显示";
      photo.replaceWith(message);
    }

    photo.addEventListener("error", showPlaceholder, { once: true });
    if (photo.complete && photo.naturalWidth === 0) showPlaceholder();
  }

  if (slides.length < 2) return;
  controls.hidden = false;
  let selected = -1;
  let lastWidth = 0;

  function updatePosition() {
    const width = track.getBoundingClientRect().width;
    if (!width) return;
    if (width !== lastWidth) {
      lastWidth = width;
      // Keep the current photo in view after a rotation or window resize.
      if (selected >= 0) track.scrollLeft = slides[selected].offsetLeft;
    }
    const nearest = Math.round(track.scrollLeft / width);
    const index = Math.max(0, Math.min(slides.length - 1, nearest));
    if (selected === index) return;
    selected = index;
    position.textContent = `${index + 1} / ${slides.length}`;
    previous.disabled = index === 0;
    next.disabled = index === slides.length - 1;
  }

  function goTo(index) {
    if (!slides[index]) return;
    track.scrollLeft = slides[index].offsetLeft;
    updatePosition();
  }

  previous.addEventListener("click", () => goTo(selected - 1));
  next.addEventListener("click", () => goTo(selected + 1));
  track.addEventListener("scroll", updatePosition, { passive: true });
  track.addEventListener("keydown", (event) => {
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
      event.preventDefault();
      goTo(selected + (event.key === "ArrowLeft" ? -1 : 1));
    }
  });
  window.addEventListener("resize", updatePosition);
  window.addEventListener("pageshow", updatePosition);
  updatePosition();
}

function initNativeHeartEffects(status) {
  const arts = document.querySelectorAll("template.heart-effect-art");
  const panel = document.createElement("div");
  panel.id = "heartpair-motion";
  panel.hidden = true;
  status.after(panel);

  const player = document.createElement("div");
  player.className = "hm-playing";
  panel.appendChild(player);
  const announcement = document.createElement("span");
  announcement.className = "heart-effect-announcement";
  announcement.setAttribute("role", "status");
  announcement.setAttribute("aria-atomic", "true");
  panel.appendChild(announcement);
  let timer;

  function stop() {
    window.clearTimeout(timer);
    panel.hidden = true;
    panel.removeAttribute("data-effect");
    player.textContent = "";
    announcement.textContent = "";
  }

  // Native supplies one choice per accepted send. Rendering and the delivery receipt are independent.
  window.playHeartEffect = (index) => {
    if (!Number.isInteger(index) || index < 0 || index >= arts.length) return;
    window.clearTimeout(timer);
    const template = arts[index];
    player.textContent = "";
    player.appendChild(template.content.cloneNode(true));
    panel.dataset.effect = template.dataset.effect;
    panel.hidden = false;
    announcement.textContent = template.dataset.label + "，想你";
    const box = panel.getBoundingClientRect();
    if (box.top < 0 || box.bottom > window.innerHeight) panel.scrollIntoView({block: "nearest"});
    timer = window.setTimeout(stop, Number(player.firstElementChild.dataset.duration));
  };

  window.addEventListener("pagehide", stop);
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) stop();
  });
}

function initHeartbeat() {
  const button = document.querySelector("#heartbeat-button");
  if (!button) return;
  const icon = button.querySelector(".heart-icon");
  const status = document.querySelector("#heartbeat-status");
  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
  let animation;

  const label = document.querySelector("#heart-label");
  const nativeAlbum = window.location.origin === "https://appassets.androidplatform.net";
  if (nativeAlbum) {
    initNativeHeartEffects(status);
    label.textContent = "心动";
    button.href = "./heart";
    document.querySelector("#pair-link").hidden = false;
    window.updateHeartPairStatus = (message, enabled) => {
      status.textContent = message;
      button.setAttribute("aria-disabled", String(!enabled));
    };
  } else if (/Android/i.test(navigator.userAgent)) {
    const download = "https://lexstark335-ctrl.github.io/NFCbracelet/downloads/HeartPair.apk";
    button.href = "intent://lexstark335-ctrl.github.io/NFCbracelet/#Intent;scheme=https;" +
      "package=io.sunset.heartpair;S.browser_fallback_url=" + encodeURIComponent(download) + ";end";
    document.querySelector("#install-link").hidden = false;
  } else {
    label.textContent = "下载心动安卓 App";
  }

  button.addEventListener("click", (event) => {
    if (button.getAttribute("aria-disabled") === "true") {
      event.preventDefault();
      return;
    }
    if (!nativeAlbum && !reducedMotion.matches && typeof icon.animate === "function") {
      if (animation) animation.cancel();
      animation = icon.animate(
        [
          { transform: "scale(1)" },
          { transform: "scale(1.3)", offset: 0.35 },
          { transform: "scale(1)" },
        ],
        { duration: 380, easing: "ease-in-out" },
      );
    }
  });
}

initPhotoGallery();
initHeartbeat();

dateButton.addEventListener("click", () => {
  const expanded = dates.hidden;
  dates.hidden = !expanded;
  dateButton.setAttribute("aria-expanded", String(expanded));
  dateButton.textContent = expanded ? "收起日期" : "查看日期";
});

let refreshTimer;

function refreshDates() {
  const now = new Date();
  const today = beijingParts(now);
  const summary = dateSummary(today);
  const started = summary.daysSinceStart >= 0;
  const anniversary = summary.anniversaryNumber === 1
    ? "一周年"
    : `第 ${summary.anniversaryNumber} 周年`;

  dayPrefix.textContent = started ? "在一起第" : "距离起始日还有";
  dayNumber.textContent = started ? summary.daysSinceStart + 1 : -summary.daysSinceStart;
  showCalendarDate(startDate, summary.startDay);
  showCalendarDate(todayDate, summary.todayDay);
  showCalendarDate(anniversaryDate, summary.anniversaryDay);
  anniversaryLabel.textContent = anniversary;
  anniversaryStatus.textContent = summary.daysUntilAnniversary === 0
    ? `今天是${anniversary}`
    : `还有 ${summary.daysUntilAnniversary} 天`;

  window.clearTimeout(refreshTimer);
  refreshTimer = window.setTimeout(refreshDates, msUntilBeijingMidnight(now, today));
}

refreshDates();
window.addEventListener("pageshow", refreshDates);
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible") {
    refreshDates();
  }
});
