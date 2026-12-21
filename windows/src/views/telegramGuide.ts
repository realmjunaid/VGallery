import { openUrl } from "../lib/api";
import { h, toast } from "../lib/dom";

const STEPS = [
  "Open my.telegram.org and enter your phone number with the country code (+880…).",
  "Telegram sends a code to your Telegram app, not by SMS. Enter it on the site.",
  "Click \"API development tools\".",
  "First time only: set App title to VGallery Drive, pick any short name (letters and numbers, 5–32), choose Desktop, then click \"Create application\".",
  "Copy \"App api_id\" and \"App api_hash\".",
  "Paste them in the api_id and api_hash boxes here and save.",
  "Open the TeleDrive tab and sign in with your phone number, the Telegram code, and your two-step password if you have one.",
];

/** Step-by-step help for getting api_id and api_hash. */
export function telegramGuide(open: boolean): HTMLElement {
  const details = h(
    "details",
    { class: "tg-guide" },
    h("summary", {}, "How to get api_id and api_hash"),
    h("ol", {}, ...STEPS.map((step) => h("li", {}, step))),
    h("p", {}, "If the site only shows \"ERROR\", turn off your VPN or try another browser. Keep api_hash private."),
    h(
      "button",
      {
        class: "btn btn-ghost",
        type: "button",
        onclick: () => {
          void openUrl("https://my.telegram.org").catch((error) => toast(String(error), "error"));
        },
      },
      "Open my.telegram.org",
    ),
  ) as HTMLDetailsElement;
  details.open = open;
  return details;
}
