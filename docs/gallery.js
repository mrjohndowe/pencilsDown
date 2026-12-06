const gallery = document.querySelector("#gallery");
const status = document.querySelector("#gallery-status");
const filters = [...document.querySelectorAll("[data-source]")];
const videoId = /^[\w-]{11}$/;
const imagePath = /^artwork\/[\w-]+\.(?:png|jpe?g|webp)$/i;
const submissionImage = /^submissions\/issue-\d+\/media-\d+\.(?:png|jpe?g|gif|webp)$/i;
const submissionVideo = /^submissions\/issue-\d+\/media-\d+\.(?:mp4|mov|webm)$/i;
let drawings = [];

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function sourceUrl(drawing) {
  try {
    const url = new URL(drawing.url);
    if (url.protocol === "https:" && !url.username && !url.password) return url.href;
  } catch {
    // A video-only entry links back to the uploader's showcase.
  }
  return videoId.test(drawing.youtube ?? "") ? `https://www.youtube.com/watch?v=${drawing.youtube}` : null;
}

function addPreview(card, drawing) {
  if (Array.isArray(drawing.media) && drawing.media.length) {
    const media = element("div");
    for (const attachment of drawing.media) {
      const label = `${drawing.title} by ${drawing.artist}`;
      if (attachment.kind === "image" && submissionImage.test(attachment.path)) {
        const image = element("img");
        image.loading = "lazy";
        image.decoding = "async";
        image.alt = label;
        image.src = attachment.path;
        media.append(image);
      } else if (attachment.kind === "video" && submissionVideo.test(attachment.path)) {
        const video = element("video");
        video.controls = true;
        video.playsInline = true;
        video.preload = "none";
        video.setAttribute("aria-label", label);
        video.src = attachment.path;
        if (attachment.poster === attachment.path.replace(/\.[^.]+$/, "-poster.jpg")) {
          video.poster = attachment.poster;
        }
        const download = element("a", "Open video");
        download.href = attachment.path;
        video.append(download);
        media.append(video);
      }
    }
    if (media.childElementCount) card.prepend(media);
    return;
  }
  const image = element("img");
  image.loading = "lazy";
  image.decoding = "async";
  if (imagePath.test(drawing.image ?? "")) {
    image.src = drawing.image;
    image.alt = drawing.alt || `${drawing.title} by ${drawing.artist}`;
    card.prepend(image);
  } else if (videoId.test(drawing.youtube ?? "")) {
    const play = element("button", "", "video-preview");
    play.type = "button";
    play.setAttribute("aria-label", `Play PENUP showcase for ${drawing.artist}`);
    image.src = `https://i.ytimg.com/vi/${drawing.youtube}/hqdefault.jpg`;
    image.alt = "";
    play.append(image, element("span", "▶ Play showcase"));
    card.prepend(play);
    play.addEventListener("click", () => {
      const player = element("iframe");
      player.title = `PENUP showcase for ${drawing.artist}`;
      player.src = `https://www.youtube-nocookie.com/embed/${drawing.youtube}?autoplay=1`;
      player.allow = "autoplay; encrypted-media; picture-in-picture; fullscreen";
      player.allowFullscreen = true;
      play.replaceWith(player);
      player.focus();
    });
  }
}

function drawingCard(drawing) {
  const card = element("article", "", "card");
  const details = element("div", "", "details");
  const content = element("div");
  const title = element("h2", drawing.title);
  content.append(title, element("p", drawing.artist));
  if (drawing.caption) content.append(element("p", drawing.caption));
  const url = sourceUrl(drawing);
  if (url) {
    const link = element("a", drawing.youtube ? "View source ↗" : "View original ↗");
    link.href = url;
    content.append(link);
  }
  details.append(element("span", drawing.source, "tag"));
  if (drawing.nsfw === true) {
    details.append(element("span", "NSFW", "tag sensitive"));
    const reveal = element("button", "Show drawing", "reveal");
    reveal.type = "button";
    reveal.setAttribute("aria-expanded", "false");
    content.hidden = true;
    details.append(reveal);
    reveal.addEventListener("click", () => {
      const show = content.hidden;
      content.hidden = !show;
      reveal.textContent = show ? "Hide drawing" : "Show drawing";
      reveal.setAttribute("aria-expanded", String(show));
      if (show) addPreview(card, drawing);
      else if (card.firstElementChild !== details) card.firstElementChild.remove();
    });
  } else {
    addPreview(card, drawing);
  }
  details.append(content);
  card.append(details);
  return card;
}

function showDrawings(source) {
  const visible = drawings.filter(drawing => source === "all" || source === drawing.source);
  gallery.replaceChildren(...visible.map(drawingCard));
  status.hidden = visible.length > 0;
  status.textContent = visible.length ? "" : "No drawings have been published in this collection yet.";
  filters.forEach(button => button.setAttribute("aria-pressed", String(button.dataset.source === source)));
}

fetch("./drawings.json")
  .then(response => {
    if (!response.ok) throw new Error("Gallery manifest could not be loaded");
    return response.json();
  })
  .then(entries => {
    drawings = entries;
    filters.forEach(button => button.addEventListener("click", () => showDrawings(button.dataset.source)));
    showDrawings("all");
  })
  .catch(() => { status.textContent = "The gallery could not load. Refresh to try again."; });
