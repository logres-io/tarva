import { randomUUID } from "node:crypto";
import type { MailAttachment, MailMessage } from "./storage-mail.js";

export interface MailAddress {
  readonly email: string;
  readonly name?: string;
}

function oneLine(value: string): string {
  return value.replace(/[\r\n]+/g, " ").trim();
}

/** Reads `ada@example.com` or `Ada Lovelace <ada@example.com>`. */
export function parseAddress(value: string): MailAddress {
  const text = oneLine(value);
  const match = /^(.*)<([^<>]*)>$/.exec(text);
  if (!match) return { email: text };
  const name = match[1]!.trim().replace(/^"(.*)"$/, "$1").replace(/\\(.)/g, "$1");
  return { email: match[2]!.trim(), ...(name ? { name } : {}) };
}

const isPlain = (text: string) => /^[\x20-\x7e]*$/.test(text);

/** Encodes header text that is not plain ASCII as RFC 2047 words of at most 75 characters. */
function headerText(value: string): string {
  const text = oneLine(value);
  if (isPlain(text)) return text;
  const words: string[] = [];
  let word = "";
  for (const char of text) {
    if (Buffer.byteLength(word + char) > 45) {
      words.push(word);
      word = "";
    }
    word += char;
  }
  words.push(word);
  return words.map((w) => `=?UTF-8?B?${Buffer.from(w).toString("base64")}?=`).join("\r\n ");
}

const quoted = (text: string) => `"${text.replace(/(["\\])/g, "\\$1")}"`;

export function formatAddress(value: string): string {
  const { email, name } = parseAddress(value);
  if (!name) return email;
  return `${isPlain(name) ? quoted(name) : headerText(name)} <${email}>`;
}

function base64Lines(data: Uint8Array): string {
  return Buffer.from(data).toString("base64").replace(/.{76}(?=.)/g, "$&\r\n");
}

interface Part {
  readonly headers: readonly string[];
  readonly body: string;
}

function textPart(type: "plain" | "html", text: string): Part {
  const body = text.replace(/\r\n|\r|\n/g, "\r\n");
  const header = `Content-Type: text/${type}; charset="utf-8"`;
  // Mail servers may refuse or break longer lines and other bytes.
  if (/^[\x09\x0d\x0a\x20-\x7e]*$/.test(body) && body.split("\r\n").every((line) => line.length <= 990)) {
    return { headers: [header], body };
  }
  return {
    headers: [header, "Content-Transfer-Encoding: base64"],
    body: base64Lines(Buffer.from(body)),
  };
}

function multipart(kind: "alternative" | "mixed", parts: readonly Part[]): Part {
  const boundary = `tarva_${randomUUID().replace(/-/g, "")}`;
  const sections = parts.map((part) => `--${boundary}\r\n${part.headers.join("\r\n")}\r\n\r\n${part.body}\r\n`);
  return {
    headers: [`Content-Type: multipart/${kind}; boundary="${boundary}"`],
    body: `${sections.join("")}--${boundary}--`,
  };
}

/** The attachment's content as bytes. */
export function attachmentBytes(attachment: MailAttachment): Buffer {
  const { content } = attachment;
  return typeof content === "string" ? Buffer.from(content) : Buffer.from(content);
}

export function attachmentType(attachment: MailAttachment): string {
  return oneLine(attachment.contentType ?? "application/octet-stream");
}

function attachmentPart(attachment: MailAttachment): Part {
  const name = oneLine(attachment.filename);
  let filename = `filename=${quoted(name.replace(/[^\x20-\x7e]/g, "_"))}`;
  if (!isPlain(name)) {
    const encoded = encodeURIComponent(name).replace(/['()*]/g, (c) => `%${c.charCodeAt(0).toString(16)}`);
    filename += `;\r\n filename*=UTF-8''${encoded}`;
  }
  return {
    headers: [
      `Content-Type: ${attachmentType(attachment)}`,
      `Content-Disposition: attachment; ${filename}`,
      "Content-Transfer-Encoding: base64",
    ],
    body: base64Lines(attachmentBytes(attachment)),
  };
}

/** Builds the message as it is sent over SMTP, without the Bcc recipients. */
export function buildMime(message: MailMessage, defaultFrom: string, now: Date): string {
  const from = message.from ?? defaultFrom;
  const domain = parseAddress(from).email.split("@")[1] || "tarva.local";
  const list = (addresses: readonly string[]) => addresses.map(formatAddress).join(",\r\n ");
  const headers = [
    `From: ${formatAddress(from)}`,
    ...(message.to.length > 0 ? [`To: ${list(message.to)}`] : []),
    ...(message.cc && message.cc.length > 0 ? [`Cc: ${list(message.cc)}`] : []),
    ...(message.replyTo ? [`Reply-To: ${formatAddress(message.replyTo)}`] : []),
    `Subject: ${headerText(message.subject)}`,
    `Date: ${now.toUTCString().replace("GMT", "+0000")}`,
    `Message-ID: <${randomUUID()}@${domain}>`,
    "MIME-Version: 1.0",
  ];
  const texts: Part[] = [];
  if (message.text !== undefined || !message.html) texts.push(textPart("plain", message.text ?? ""));
  if (message.html) texts.push(textPart("html", message.html));
  let part = texts.length > 1 ? multipart("alternative", texts) : texts[0]!;
  if (message.attachments && message.attachments.length > 0) {
    part = multipart("mixed", [part, ...message.attachments.map(attachmentPart)]);
  }
  return `${[...headers, ...part.headers].join("\r\n")}\r\n\r\n${part.body}`;
}
