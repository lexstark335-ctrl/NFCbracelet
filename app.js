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
  const parts = Object.fromEntries(
    beijingClock.formatToParts(instant).map(({ type, value }) => [type, value]),
  );
  return {
    year: Number(parts.year),
    month: Number(parts.month),
    day: Number(parts.day),
    hour: Number(parts.hour),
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
  let anniversaryDay = calendarDay({ ...START_DATE, year: anniversaryYear });

  if (anniversaryDay < todayDay) {
    anniversaryYear += 1;
    anniversaryDay = calendarDay({ ...START_DATE, year: anniversaryYear });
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

const photo = document.querySelector("#couple-photo");
const photoPlaceholder = document.querySelector("#photo-placeholder");
const dateButton = document.querySelector("#date-button");
const dates = document.querySelector("#dates");
const dayPrefix = document.querySelector("#day-prefix");
const dayNumber = document.querySelector("#day-number");
const startDate = document.querySelector("#start-date");
const todayDate = document.querySelector("#today-date");
const anniversaryLabel = document.querySelector("#anniversary-label");
const anniversaryDate = document.querySelector("#anniversary-date");
const anniversaryStatus = document.querySelector("#anniversary-status");

function showPhotoPlaceholder() {
  photo.hidden = true;
  photoPlaceholder.hidden = false;
}

photo.addEventListener("error", showPhotoPlaceholder, { once: true });
if (photo.complete && photo.naturalWidth === 0) {
  showPhotoPlaceholder();
}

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
