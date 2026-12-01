"""The only module that knows Neat's wire protocol; no runtime internals."""

import json
import time
import requests
from .errors import ServiceError


class NeatClient:
    def __init__(self, config):
        self.config = config
        self.base = config.neat_url.rstrip("/")

    def request(self, method, path, **kwargs):
        try:
            response = requests.request(
                method, self.base + path, timeout=(5, self.config.read_timeout), **kwargs
            )
            if not response.ok:
                detail = response.text[:1500]
                response.close()
                raise ServiceError(f"Neat {path}: {detail}", 502)
            return response
        except requests.Timeout as exc:
            raise ServiceError(f"Neat {path} timed out", 504) from exc
        except requests.RequestException as exc:
            raise ServiceError(f"Neat {path} unavailable: {exc}", 502) from exc

    @staticmethod
    def json_body(response):
        try:
            body = response.json()
        except ValueError as exc:
            raise ServiceError("Neat returned invalid JSON", 502) from exc
        if not isinstance(body, dict):
            raise ServiceError("Neat returned an invalid response object", 502)
        return body

    def models(self):
        with self.request("GET", "/v1/models") as response:
            return self.json_body(response)

    def set_adapter(self, name):
        endpoint = "/set_lora" if name else "/unset_lora"
        payload = {"model": self.config.model}
        if name:
            payload["name"] = name
        with self.request("POST", endpoint, json=payload) as response:
            ack = self.json_body(response)
        if (
            ack.get("status") != "ok"
            or ack.get("model") != self.config.model
            or "lora" not in ack
            or ack["lora"] != name
        ):
            raise ServiceError("Neat did not confirm the requested adapter state", 502)
        return ack

    def stop(self, model):
        with self.request("POST", "/stop", json={"model": model}) as response:
            return self.json_body(response)

    def transcribe(self, audio, filename, language="auto"):
        with self.request(
            "POST",
            "/v1/audio/transcriptions",
            data={"model": self.config.asr_model, "language": language},
            files={"file": (filename, audio, "application/octet-stream")},
        ) as response:
            result = self.json_body(response)
        if not isinstance(result.get("text"), str):
            raise ServiceError("Neat returned no transcript", 502)
        return result

    def events(self, messages, options, cancelled):
        if cancelled.is_set():
            return
        payload = {"model": self.config.model, "messages": messages, "stream": True, **options}
        encoded_at = time.monotonic()
        encoded = json.dumps(
            payload, ensure_ascii=False, separators=(",", ":"), allow_nan=False
        ).encode("utf-8")
        yield (
            "metrics",
            {
                "request_encode_ms": round((time.monotonic() - encoded_at) * 1000, 2),
                "backend_request_bytes": len(encoded),
            },
        )
        request_started = time.monotonic()
        try:
            with self.request(
                "POST",
                "/v1/chat/completions",
                data=encoded,
                headers={"Content-Type": "application/json"},
                stream=True,
            ) as response:
                yield (
                    "metrics",
                    {"backend_headers_ms": round((time.monotonic() - request_started) * 1000, 2)},
                )
                if "text/event-stream" not in response.headers.get("Content-Type", ""):
                    body = self.json_body(response)
                    if "error" in body:
                        raise ServiceError(str(body["error"]), 502)
                    choice = body["choices"][0]
                    if not cancelled.is_set():
                        yield "text", choice["message"].get("content") or ""
                        yield "finish", choice.get("finish_reason") or "stop"
                    return
                response.encoding = "utf-8"
                lines, finished = [], False
                for line in response.iter_lines(decode_unicode=True, chunk_size=1):
                    if cancelled.is_set():
                        return
                    if line.startswith("data:"):
                        lines.append(line[5:].lstrip())
                    elif not line and lines:
                        data = "\n".join(lines)
                        lines.clear()
                        if data == "[DONE]":
                            if not finished:
                                yield "finish", "stop"
                            return
                        event = json.loads(data)
                        if "error" in event:
                            raise ServiceError(str(event["error"]), 502)
                        metrics = {k: event[k] for k in ("ttft", "tps") if k in event}
                        if metrics:
                            yield "metrics", metrics
                        for choice in event.get("choices", []):
                            if choice.get("index", 0) != 0:
                                continue
                            if choice.get("delta", {}).get("content"):
                                yield "text", choice["delta"]["content"]
                            if choice.get("finish_reason"):
                                finished = True
                                yield "finish", choice["finish_reason"]
                if not finished and not cancelled.is_set():
                    raise ServiceError("Neat stream ended before completion", 502)
        except requests.RequestException as exc:
            raise ServiceError(f"Neat stream failed: {exc}", 502) from exc
