// Marks the kind of phone, so that its download button is the filled one. Both buttons stay shown.
// It reads only the browser's own platform and user agent, and sends nothing.
(function () {
  var ua = navigator.userAgent || "";
  var platform = (navigator.userAgentData && navigator.userAgentData.platform) || "";
  // iPadOS asks for desktop pages as a Mac, which has no touch screen.
  if (/iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1)) {
    document.documentElement.dataset.phone = "iphone";
    // Its button comes first too, in the page and so in the tab order, not only on screen.
    document.addEventListener("DOMContentLoaded", function () {
      document.querySelectorAll(".get").forEach(function (get) {
        var ios = get.querySelector(".for-iphone");
        if (ios) get.prepend(ios.parentElement);
      });
    });
  } else if (platform === "Android" || /Android/.test(ua)) {
    document.documentElement.dataset.phone = "android";
  }
})();
