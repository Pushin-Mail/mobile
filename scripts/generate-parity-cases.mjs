import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [coreDir, outFile, seedText = "1", countText = "20000"] = process.argv.slice(2);
if (!coreDir || !outFile) throw new Error("Usage: generate-parity-cases.mjs <core folder> <output file> [seed] [cases]");

const load = (file) => import(pathToFileURL(path.resolve(coreDir, "src/core", file)).href);
const rules = await load("rules.js");
const format = await load("notification-format.js");
const { normalizeEnvelope } = await load("envelope.js");
const { stripHtml } = await load("parse-email.js");
const prompts = await load("prompt-profile.js");

let state = Number(seedText) >>> 0;
const random = () => {
  state = (state + 0x6d2b79f5) >>> 0;
  let t = state;
  t = Math.imul(t ^ (t >>> 15), t | 1);
  t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};
const int = (max) => Math.floor(random() * max);
const pick = (list) => list[int(list.length)];
const chance = (odds) => random() < odds;
const many = (max, make) => Array.from({ length: int(max + 1) }, make);
const maybe = (object, key, make, odds = 0.6) => { if (chance(odds)) object[key] = make(); };

const WORDS = ["invoice", "overdue", "URGENT", "Re:", "code", "42", "1234", "P1", "café", "CAFÉ", "naïve", "是urgent的", "障害", "１２", "٤٢", "ΣΟΦΙΑ", "straße", "😀", "👩‍💻", "❤", "foo_bar", "a-b.c", "x{1}", "[ok]", "<b>", "&amp;", "\"quoted\"", "O'Neil", "don't", "", "—", "\ud83d", "$100", "50%", "C:\\temp"];
const GAPS = [" ", " ", " ", "\n", "\r\n", "\t", "\u00a0", "\u3000", "\ufeff", "\u0085", "\u2028", "", ", "];
const phrase = (max = 8) => many(max, () => pick(WORDS) + pick(GAPS)).join("");
const HOSTS = ["example.com", "Mail.Example.com", "example.org", "sub.example.co.uk", "localhost"];
const NAMES = ["Ann Example", "\"Ann, Example\"", "'Bob'", "ÉLODIE", "Unknown Sender", "unknown sender", "İpek", "张伟", "Ann <x>", " ", ""];
const address = () => pick(["ann", "Ann.Example", "no-reply", "a+b", "élodie", ""]) + pick(["@", "@", "@", ""]) + pick(HOSTS);
const senderText = () => pick([address, () => `${pick(NAMES)} <${address()}>`, () => `${pick(NAMES)}<${address()}> `, () => `@${pick(["ann", "ann.b", "Ann"])}`, () => pick(NAMES), () => ` ${address()} <`, () => `<${address()}> ${address()}`])();
const senderObject = () => {
  const sender = {};
  maybe(sender, "id", () => pick(["U123", "u123", " 42 ", 42, ""]));
  maybe(sender, "handle", () => pick(["@ann", "Ann", "@ann_b", ""]));
  maybe(sender, pick(["displayName", "name"]), () => pick(NAMES));
  maybe(sender, pick(["address", "email"]), address);
  return sender;
};
const wildcard = (text) => {
  const letters = [...text];
  return chance(0.3) ? [...letters.slice(0, int(letters.length + 1)), "*", ...letters.slice(int(letters.length + 1))].join("") : text;
};
const senderPattern = () => wildcard(pick([address, () => `@${pick(HOSTS)}`, () => pick(HOSTS), () => pick(NAMES), () => `${pick(["id", "handle", "name", "email", "ID", "other"])}:${pick(["", " "])}${pick(["U123", "@ann", "ann", address(), pick(NAMES), pick(HOSTS), `@${pick(HOSTS)}`])}`, () => `*${pick(HOSTS)}`])());
const conversation = () => ({ id: pick(["C1", "c1", "team-chat", "", "😀"]), type: pick(["dm", "group", "Channel", "email", "bogus", ""]), name: pick(["Team Chat", "ÉQUIPE", "ops\nalerts", "", " C1 "]) });
const conversationPattern = () => wildcard(pick([() => conversation().id, () => conversation().name, () => `${pick(["id", "type", "name", "NAME", "x"])}:${pick([conversation().id, conversation().type, conversation().name])}`])());

const CLASS_PARTS = ["a-z", "0-9", "\\d", "\\w", "\\s", "\\D", "\\W", "\\S", "é", "_", "-", ".", "\\-", "\\]", "^", "&&", "[", "|", "#", " ", "\\n", "\\b", "\\u0041", "\\x41"];
const ATOMS = ["a", "e", "foo", "urgent", "invoice", "overdue", "é", "É", ".", "\\d", "\\D", "\\w", "\\W", "\\s", "\\S", "\\b", "\\B", "^", "$", "\\.", "\\$", "\\/", "\\{", "}", "]", "-", " ", "\\t", "\\n", "\\r", "\\v", "\\0", "\\x41", "\\u00e9", "\\cA", "1", "42", "😀", "是", "#", "&&", "~"];
const UNICODE_ATOMS = ["\\p{L}", "\\P{L}", "\\p{Lu}", "\\p{N}", "\\p{Script=Greek}", "\\p{Script=Han}", "\\p{Alphabetic}", "\\p{Uppercase}", "\\p{Lowercase}", "\\p{White_Space}", "\\u{1F600}", "\\p{Emoji_Presentation}", "\\p{Extended_Pictographic}"];
const regexClass = (unicode) => `[${chance(0.35) ? "^" : ""}${many(3, () => pick(unicode ? CLASS_PARTS.filter((part) => part !== "&&") : CLASS_PARTS)).join("")}${unicode && chance(0.2) ? pick(UNICODE_ATOMS) : ""}]`;
const regexBody = (unicode, depth = 0, inLookbehind = false) => {
  const parts = Array.from({ length: 1 + int(depth ? 2 : 3) }, () => {
    const kind = random();
    let atom;
    if (kind < 0.22) atom = regexClass(unicode);
    else if (kind < 0.36 && depth < 2) {
      const opening = pick(["(", "(?:", "(?=", "(?!", "(?<=", "(?<!"]);
      atom = `${opening}${regexBody(unicode, depth + 1, inLookbehind || opening.startsWith("(?<"))})`;
    }
    else if (unicode && kind < 0.5) atom = pick(UNICODE_ATOMS);
    else atom = pick(ATOMS);
    const repeats = atom.startsWith("(") ? ["?", "{2}", "??"] : ["*", "+", "?", "{2}", "{1,3}", "{0,}", "*?", "+?", "??"];
    const repeatable = !(inLookbehind && atom.startsWith("(")) && (unicode || !/\p{Surrogate}|[\u{10000}-\u{10ffff}]$/u.test(atom));
    return atom + (repeatable && chance(0.3) ? pick(repeats) : "");
  });
  return parts.join("") + (chance(0.12) ? `|${regexBody(unicode, depth + 1, inLookbehind)}` : "");
};
const LEGACY_OCTAL = /\\0\d/;
const regexRule = () => {
  const unicode = pick(["", "", "", "u", "u", "v"]);
  const flags = pick(["", "i", "m", "s", "g", "im", "is", "y", "ii", "x"]) + unicode;
  const captured = pick(["", "", "", "(", "(?<word>"]);
  const body = captured
    ? `${captured}${pick(["a", "1", "foo", "\\w", "[a-f]"])})(?:${regexBody(Boolean(unicode), 1)})${captured === "(" ? "\\1" : "\\k<word>"}`
    : regexBody(Boolean(unicode));
  return LEGACY_OCTAL.test(body) ? regexRule() : `/${body}/${flags}`;
};
const regexText = () => many(6, () => pick([...ATOMS, ...WORDS].filter((part) => !part.startsWith("\\")).concat(["a", "1", " ", "_", "-", "\n", "foo", "É"]))).join("");
const keyword = () => pick([regexRule, regexRule, () => pick(WORDS), () => phrase(2), () => `/${pick(WORDS)}`])();
const list = (make) => Array.from({ length: 1 + int(3) }, make);

const number = () => pick([0, 1, -3, 1.5, 12, 1e21, 1e-7, 0.000001, 123456789012, 0.1, "7", " 8 ", "", "x", true, null]);
const scalar = () => pick(["", " ", "text", " padded ", 0, 7, 1.5, true, false, null]);
const message = () => {
  const raw = {};
  maybe(raw, "source", () => ({ kind: pick(["email", "Chat", "chat", "event", "notification", "bogus"]), provider: pick(["gmail", " slack ", "", null]) }));
  for (const key of ["id", "messageId", "message_id", "accountId", "threadId", "inReplyTo", "to", "cc", "replyTo", "date"]) maybe(raw, key, () => pick([scalar(), address(), phrase(2)]), 0.3);
  maybe(raw, "subject", () => phrase(5));
  maybe(raw, pick(["bodyText", "body", "text"]), () => phrase(30), 0.8);
  maybe(raw, pick(["bodyHtml", "html"]), html, 0.3);
  maybe(raw, "conversation", conversation, 0.5);
  maybe(raw, pick(["sender", "from"]), () => (chance(0.5) ? senderText() : senderObject()), 0.9);
  maybe(raw, "labels", () => many(3, scalar), 0.3);
  maybe(raw, "headers", () => ({ "x-test": phrase(2) }), 0.2);
  maybe(raw, "quotedMessage", () => pick([phrase(3), null, { text: phrase(3), sender: senderText(), messageId: scalar() }, { body: phrase(2), from: senderObject() }]), 0.3);
  maybe(raw, "attachmentsMeta", () => many(3, () => pick([null, "x", { name: pick(["a.pdf", "", null]), mimeType: pick(["audio/ogg", ""]), durationSec: number(), sizeBytes: number() }, { filename: "b.png", contentType: "image/png", duration: number(), size: number() }])), 0.3);
  maybe(raw, "signals", () => ({ isDirectMessage: scalar(), mentionsMe: scalar(), isReplyToMe: scalar(), isSystemEvent: scalar(), attachmentTypes: many(2, scalar) }), 0.3);
  maybe(raw, "batchMode", () => pick(["immediate", "buffered", "x"]), 0.2);
  return raw;
};
const TAGS = ["<p>", "</p>", "<br>", "<BR/>", "<div class=\"a>b\">", "</div>", "<style>p{}</style>", "<script>if(a<b){}</script>", "<style>", "<brand>", "<h1>", "</h1>", "</H7>", "&nbsp;", "&NBSP;", "&amp;lt;", "&lt;", "&#39;", "&#x1F600;", "&#128512;", "&#x0;", "&#xD83D;", "<", ">", "<>", "< b>"];
const html = () => many(10, () => pick([pick(TAGS), pick(WORDS), pick(GAPS)])).join("");
const ruleSet = () => {
  const set = {};
  maybe(set, "neverUrgentSenders", () => list(senderPattern), 0.35);
  maybe(set, "ignoreConversations", () => list(conversationPattern), 0.35);
  maybe(set, "ignoreKeywords", () => list(keyword), 0.35);
  maybe(set, "alwaysUrgentSenders", () => list(senderPattern), 0.5);
  maybe(set, "alwaysUrgentConversations", () => list(conversationPattern), 0.5);
  maybe(set, "urgentKeywords", () => list(keyword), 0.7);
  return set;
};
let fallbackId = "";
crypto.randomUUID = () => fallbackId;
const normalize = (raw, maxBodyLength, id = "fallback") => {
  fallbackId = id;
  return normalizeEnvelope(raw, { maxBodyLength });
};
const batch = (raw, maxBodyLength) => ({
  kind: "batch",
  source: raw.source,
  conversation: raw.conversation,
  messages: raw.messages.map((entry, index) => normalize(entry, maxBodyLength, `msg-${index}`)),
  contextMessages: raw.contextMessages.map((entry, index) => normalize(entry, maxBodyLength, `ctx-${index}`))
});
const batchInput = () => ({ source: { kind: pick(["chat", "email"]), provider: "slack" }, conversation: conversation(), messages: list(message), contextMessages: many(2, message) });
const category = () => ({ id: pick(["work", "critical", "Notify Me", "news", "", "dont_notify"]), label: pick(["Work", "", phrase(2)]), priority: pick([0, 1, 2, 3, 9, -1, "2", null]), notify: pick(["always", "never", "if_urgent", "bogus"]), enabled: pick([true, false, null]), quietHoursOverride: pick([true, false]), promptGuidance: phrase(4) });
const profile = () => pick([null, { id: pick(["p", ""]), name: pick(["Profile", ""]), ...(chance(0.3) ? { mode: "boxes", priorityMode: chance(0.5) } : {}), ...(chance(0.5) ? { systemPrompt: phrase(3) } : {}), categories: many(4, category) }]);
const promptSettings = () => ({ sensitivity: pick(["high", "low", "normal"]), summarize: chance(0.7) });
const template = () => many(6, () => pick(["{{sender}}", "{{subject}}", "{{body}}", "{{to}}", "{{date}}", "{{ sender }}", "$1 $& ", phrase(2)])).join("");
const clock = () => `${pick(["", " "])}${pick(["0", "7", "07", "22", "23", "24", "٠٧"])}:${pick(["00", "30", "59", "60", "5"])}`;
const limit = () => pick([-1, 0, 1, 2, 3, 4, 5, 10, 40, 120]);

const verdict = (message, ruleLists) => {
  const result = rules.evaluatePreRules(message, { rules: ruleLists });
  return result && { ...result, _ruleMatch: undefined, matchedRule: result._ruleMatch.rule, matchedPattern: result._ruleMatch.pattern };
};

const COMPARISONS = {
  keyword: () => { const input = { text: pick([regexText, regexText, () => phrase(14)])(), keywords: [keyword()] }; return [input, rules.matchesKeyword(input.text, input.keywords)]; },
  senderPattern: () => { const input = { sender: chance(0.5) ? senderText() : normalize({ sender: senderObject() }).sender, patterns: list(senderPattern) }; return [input, rules.matchesSenderPattern(input.sender, input.patterns)]; },
  conversationPattern: () => { const input = { conversation: conversation(), patterns: list(conversationPattern) }; return [input, rules.matchesConversationPattern(input.conversation, input.patterns)]; },
  preRules: () => { const input = { message: message(), rules: ruleSet(), maxBodyLength: pick([5, 40, 2000]) }; return [input, verdict(normalize(input.message, input.maxBodyLength), input.rules)]; },
  preRulesBatch: () => { const input = { ...batchInput(), rules: ruleSet(), maxBodyLength: pick([5, 40, 2000]) }; return [input, verdict(batch(input, input.maxBodyLength), input.rules)]; },
  quietHours: () => { const input = { quietHours: { enabled: chance(0.9), start: clock(), end: clock(), timezoneOffsetMinutes: pick([0, 480, -300, 345, 840, -720]) }, nowMs: Date.UTC(2027, 0, 1) + int(172800) * 1000 }; return [input, rules.isWithinQuietHours(input.quietHours, new Date(input.nowMs))]; },
  envelope: () => { const input = { message: message(), maxBodyLength: pick([0, 5, 40, 2000]) }; return [input, normalize(input.message, input.maxBodyLength)]; },
  stripHtml: () => { const input = { html: html() }; return [input, stripHtml(input.html)]; },
  truncateText: () => { const input = { text: phrase(), max: limit() }; return [input, format.truncateText(input.text, input.max)]; },
  truncateUtf8Bytes: () => { const input = { text: phrase(), max: limit() }; return [input, format.truncateUtf8Bytes(input.text, input.max)]; },
  escapeMarkupBounded: () => { const input = { text: phrase(), max: limit() }; return [input, format.escapeMarkupBounded(input.text, input.max)]; },
  shortSender: () => { const input = { sender: senderText() }; return [input, format.formatShortSender(input.sender)]; },
  emailTitle: () => { const input = { sender: senderText(), subject: phrase(4), title: phrase(2), max: limit() }; return [input, format.buildEmailTitle(input, input.max)]; },
  boundedMessage: () => { const input = { header: phrase(3), body: phrase(10), footer: phrase(3) }; maybe(input, "maxLength", limit); maybe(input, "maxBytes", limit); return [input, format.composeBoundedMessage(input)]; },
  prompt: () => { const input = { message: message(), profile: profile(), settings: promptSettings() }; return [input, prompts.composePrompt(input.profile && prompts.normalizePromptProfile(input.profile), normalize(input.message, 2000), input.settings)]; },
  promptBatch: () => { const input = { ...batchInput(), profile: profile(), settings: promptSettings() }; return [input, prompts.composePrompt(input.profile && prompts.normalizePromptProfile(input.profile), batch(input, 2000), input.settings)]; },
  legacyPrompt: () => { const input = { message: message(), template: template(), settings: promptSettings() }; return [input, prompts.renderLegacyPrompt(input.template, normalize(input.message, 2000), input.settings)]; }
};

const engineSplitsEmoji = (input) => {
  const keywords = [input.keywords, input.rules?.ignoreKeywords, input.rules?.urgentKeywords].flatMap((found) => found ?? []);
  const splits = keywords.some((rule) => rule.startsWith("/") && rule.lastIndexOf("/") > 0 && (/\(\?<[=!]/.test(rule) || !/[uv]/.test(rule.slice(rule.lastIndexOf("/")))));
  return splits && /[\u{10000}-\u{10ffff}]/u.test(JSON.stringify(input));
};

const names = Object.keys(COMPARISONS);
const lines = Array.from({ length: Number(countText) }, (_, index) => {
  const name = index % 3 === 0 ? "keyword" : names[index % names.length];
  let result;
  do result = COMPARISONS[name]();
  while (engineSplitsEmoji(result[0]));
  return JSON.stringify({ name, input: result[0], expected: result[1] });
});
mkdirSync(path.dirname(path.resolve(outFile)), { recursive: true });
writeFileSync(outFile, `${lines.join("\n")}\n`);
const matched = lines.filter((line) => line.startsWith("{\"name\":\"keyword\"") && !line.endsWith("\"expected\":null}")).length;
console.log(`Wrote ${lines.length} cases with seed ${seedText}; ${matched} keyword rules match their text`);
