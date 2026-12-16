import { icon, type IconName } from "./icons";

type Props = Record<string, unknown>;
type Child = Node | string | number | null | undefined | false;

/** Tiny hyperscript: attributes, events (onclick), dataset, class and style. */
export function h<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  props: Props = {},
  ...children: Child[]
): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value === undefined || value === null || value === false) continue;
    if (key === "class") {
      el.className = String(value);
    } else if (key === "dataset") {
      Object.assign(el.dataset, value as Record<string, string>);
    } else if (key === "style" && typeof value === "object") {
      Object.assign(el.style, value as Record<string, string>);
    } else if (key === "html") {
      el.innerHTML = String(value);
    } else if (key.startsWith("on") && typeof value === "function") {
      el.addEventListener(key.slice(2).toLowerCase(), value as EventListener);
    } else if (key in el) {
      (el as unknown as Record<string, unknown>)[key] = value;
    } else {
      el.setAttribute(key, String(value));
    }
  }
  for (const child of children) {
    if (child === null || child === undefined || child === false) continue;
    el.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return el;
}

export function clear(el: Element): void {
  while (el.firstChild) el.removeChild(el.firstChild);
}

// --- motion helpers ---------------------------------------------------------
//
// Views rebuild their DOM on every paint, so a plain CSS animation would replay
// on each data refresh. These helpers let a node animate exactly once (or every
// time, for transient surfaces such as sheet contents), and let a node play a
// short exit before the caller re-renders.

const enteredKeys = new Set<string>();

/** Fade + slide an element in, every time it is called. */
export function enterNow(el: HTMLElement, slot = 0): HTMLElement {
  el.classList.add("enter");
  el.style.animationDelay = `${Math.min(Math.max(0, slot), 8) * 20}ms`;
  return el;
}

/** Fade + slide in only the first time `key` is seen; later renders stay still. */
export function enterOnce(el: HTMLElement, key: string, slot = 0): HTMLElement {
  if (enteredKeys.has(key)) return el;
  // A long-running window must not grow this set forever.
  if (enteredKeys.size > 4096) enteredKeys.clear();
  enteredKeys.add(key);
  return enterNow(el, slot);
}

/**
 * Play the exit animation on an element and resolve when it is done (or after a
 * safety timeout when the element is gone or motion is reduced).
 */
export function animateOut(el: Element, ms = 140): Promise<void> {
  if (!el.isConnected) return Promise.resolve();
  return new Promise((resolve) => {
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      el.removeEventListener("animationend", finish);
      resolve();
    };
    el.classList.add("leave");
    el.addEventListener("animationend", finish, { once: true });
    window.setTimeout(finish, ms + 80);
  });
}

export function iconButton(
  name: IconName,
  label: string,
  onClick: (event: MouseEvent) => void,
  extraClass = "",
): HTMLButtonElement {
  const button = h(
    "button",
    {
      class: `icon-btn ${extraClass}`.trim(),
      type: "button",
      title: label,
      "aria-label": label,
      onclick: onClick,
    },
    icon(name, 19),
  );
  return button;
}

export function toast(message: string, kind: "info" | "error" = "info"): void {
  const root = document.getElementById("toast-root");
  if (!root) return;
  const node = h(
    "div",
    { class: `toast ${kind === "error" ? "toast-error" : ""}`.trim(), role: kind === "error" ? "alert" : "status" },
    message,
  );
  root.append(node);
  requestAnimationFrame(() => node.classList.add("show"));
  window.setTimeout(() => {
    node.classList.remove("show");
    node.classList.add("leaving");
    window.setTimeout(() => node.remove(), 220);
  }, 2800);
}

export interface DialogAction {
  label: string;
  value: boolean;
  danger?: boolean;
  primary?: boolean;
}

let overlaySeq = 0;

function focusablesIn(root: HTMLElement): HTMLElement[] {
  return [...root.querySelectorAll<HTMLElement>(
    'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
  )].filter((node) => node.offsetParent !== null || node === document.activeElement);
}

/** Keep Tab inside a modal, the way a native Windows dialog behaves. */
function trapTab(root: HTMLElement, event: KeyboardEvent): void {
  if (event.key !== "Tab") return;
  const items = focusablesIn(root);
  if (items.length === 0) {
    event.preventDefault();
    return;
  }
  const first = items[0];
  const last = items[items.length - 1];
  const active = document.activeElement as HTMLElement | null;
  if (event.shiftKey && (active === first || !root.contains(active))) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && (active === last || !root.contains(active))) {
    event.preventDefault();
    first.focus();
  }
}

function restoreFocus(node: HTMLElement | null): void {
  if (!node || !node.isConnected) return;
  try {
    node.focus({ preventScroll: true });
  } catch {
    /* the original control is gone with its view */
  }
}

/**
 * Fade the backdrop and its panel out, then remove it. The caller has already
 * settled its promise, so this only delays the DOM removal, never the result.
 */
function dismissOverlay(backdrop: HTMLElement): void {
  if (!backdrop.isConnected) return;
  backdrop.classList.remove("show");
  backdrop.classList.add("leaving");
  window.setTimeout(() => backdrop.remove(), 200);
}

export function askDialog(options: {
  title: string;
  body?: Node | string;
  actions: DialogAction[];
  onDismissValue?: boolean;
}): Promise<boolean> {
  const root = document.getElementById("overlay-root") ?? document.body;
  return new Promise((resolve) => {
    const previous = document.activeElement as HTMLElement | null;
    const titleId = `dialog-title-${(overlaySeq += 1)}`;
    let settled = false;
    const finish = (value: boolean) => {
      if (settled) return;
      settled = true;
      document.removeEventListener("keydown", onKey);
      dismissOverlay(backdrop);
      restoreFocus(previous);
      resolve(value);
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        event.stopPropagation();
        finish(options.onDismissValue ?? false);
      } else {
        trapTab(dialog, event);
      }
    };
    const buttons = options.actions.map((action) =>
      h(
        "button",
        {
          class: `btn ${action.primary ? "btn-primary" : "btn-ghost"} ${action.danger ? "btn-danger" : ""}`.trim(),
          type: "button",
          onclick: () => finish(action.value),
        },
        action.label,
      ),
    );
    const dialog = h(
      "div",
      { class: "dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": titleId },
      h("h2", { class: "dialog-title", id: titleId }, options.title),
      options.body ? h("div", { class: "dialog-body" }, options.body) : null,
      h("div", { class: "dialog-actions" }, ...buttons),
    );
    const backdrop = h(
      "div",
      {
        class: "modal-backdrop",
        onclick: (event: MouseEvent) => {
          if (event.target === backdrop) finish(options.onDismissValue ?? false);
        },
      },
      dialog,
    );
    document.addEventListener("keydown", onKey);
    root.append(backdrop);
    requestAnimationFrame(() => { if (backdrop.isConnected && !backdrop.classList.contains("leaving")) backdrop.classList.add("show"); });
    const primary = backdrop.querySelector<HTMLButtonElement>(".btn-primary");
    (primary ?? buttons[0])?.focus({ preventScroll: true });
  });
}

/** True while a dialog or sheet owns the screen. */
export function hasOverlay(): boolean {
  return document.querySelector(".modal-backdrop") !== null;
}

/** Flat, in-app replacement for window.prompt. Resolves null when cancelled. */
export function promptDialog(options: {
  title: string;
  label?: string;
  value?: string;
  placeholder?: string;
  confirmLabel?: string;
  cancelLabel?: string;
}): Promise<string | null> {
  const root = document.getElementById("overlay-root") ?? document.body;
  return new Promise((resolve) => {
    const previous = document.activeElement as HTMLElement | null;
    const titleId = `dialog-title-${(overlaySeq += 1)}`;
    let settled = false;
    const finish = (value: string | null) => {
      if (settled) return;
      settled = true;
      document.removeEventListener("keydown", onKey);
      dismissOverlay(backdrop);
      restoreFocus(previous);
      resolve(value);
    };
    const input = h("input", {
      class: "dialog-input",
      type: "text",
      value: options.value ?? "",
      placeholder: options.placeholder ?? "",
      "aria-labelledby": titleId,
    }) as HTMLInputElement;
    const submit = () => {
      const value = input.value.trim();
      if (!value) {
        input.focus();
        return;
      }
      finish(value);
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        event.stopPropagation();
        finish(null);
      } else if (event.key === "Enter") {
        event.preventDefault();
        submit();
      } else {
        trapTab(dialog, event);
      }
    };
    const dialog = h(
      "div",
      { class: "dialog", role: "dialog", "aria-modal": "true", "aria-labelledby": titleId },
      h("h2", { class: "dialog-title", id: titleId }, options.title),
      h(
        "div",
        { class: "dialog-body" },
        options.label ? h("label", { class: "dialog-label" }, options.label) : null,
        input,
      ),
      h(
        "div",
        { class: "dialog-actions" },
        h("button", { class: "btn btn-ghost", type: "button", onclick: () => finish(null) }, options.cancelLabel ?? "Cancel"),
        h("button", { class: "btn btn-primary", type: "button", onclick: submit }, options.confirmLabel ?? "OK"),
      ),
    );
    const backdrop = h(
      "div",
      {
        class: "modal-backdrop",
        onclick: (event: MouseEvent) => {
          if (event.target === backdrop) finish(null);
        },
      },
      dialog,
    );
    document.addEventListener("keydown", onKey);
    root.append(backdrop);
    requestAnimationFrame(() => { if (backdrop.isConnected && !backdrop.classList.contains("leaving")) backdrop.classList.add("show"); });
    input.focus({ preventScroll: true });
    input.select();
  });
}

/** A modal that owns arbitrary content. Returns close() and the content node. */
export function openSheet(
  title: string,
  build: (close: () => void) => Node,
  options: { wide?: boolean } = {},
): () => void {
  const root = document.getElementById("overlay-root") ?? document.body;
  const previous = document.activeElement as HTMLElement | null;
  const titleId = `sheet-title-${(overlaySeq += 1)}`;
  let closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    document.removeEventListener("keydown", onKey);
    backdrop.classList.remove("show");
    backdrop.classList.add("leaving");
    window.setTimeout(() => backdrop.remove(), 200);
    restoreFocus(previous);
  };
  const onKey = (event: KeyboardEvent) => {
    // A confirmation dialog on top of this sheet owns Escape until it closes.
    if (document.querySelectorAll(".modal-backdrop").length > 1) return;
    if (event.key === "Escape") {
      event.preventDefault();
      close();
    } else {
      trapTab(dialog, event);
    }
  };
  const dialog = h(
    "div",
    {
      class: `sheet ${options.wide ? "sheet-wide" : ""}`.trim(),
      role: "dialog",
      "aria-modal": "true",
      "aria-labelledby": titleId,
      tabindex: "-1",
    },
    h(
      "div",
      { class: "sheet-head" },
      h("h2", { id: titleId }, title),
      iconButton("close", "Close", close),
    ),
    build(close),
  );
  const backdrop = h(
    "div",
    {
      class: "modal-backdrop",
      onclick: (event: MouseEvent) => {
        if (event.target === backdrop) close();
      },
    },
    dialog,
  );
  document.addEventListener("keydown", onKey);
  root.append(backdrop);
  requestAnimationFrame(() => { if (backdrop.isConnected && !backdrop.classList.contains("leaving")) backdrop.classList.add("show"); });
  dialog.focus({ preventScroll: true });
  return close;
}
