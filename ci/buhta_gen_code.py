#!/usr/bin/env python3
"""Код активации, как его делает Маяк Админ (BuhtaActivation.generate). Для автотеста в эмуляторе."""
import hashlib, hmac, os, sys, time

ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
EPOCH = 1_767_225_600  # 2026-01-01 UTC


def b32(data: bytes) -> str:
    out, buf, bits = [], 0, 0
    for b in data:
        buf = (buf << 8) | b
        bits += 8
        while bits >= 5:
            out.append(ALPHABET[(buf >> (bits - 5)) & 31])
            bits -= 5
    if bits:
        out.append(ALPHABET[(buf << (5 - bits)) & 31])
    return "".join(out)


def generate(secret: str, days: int) -> str:
    day = (int(time.time()) - EPOCH) // 86400
    serial = int.from_bytes(os.urandom(3), "big")
    p = bytes([1, day >> 8 & 255, day & 255, days >> 8 & 255, days & 255,
               serial >> 16 & 255, serial >> 8 & 255, serial & 255])
    tag = hmac.new(secret.encode(), p, hashlib.sha256).digest()[:7]
    s = b32(p + tag)
    return "-".join(s[i:i + 4] for i in range(0, len(s), 4))


if __name__ == "__main__":
    print(generate(os.environ.get("BUHTA_ACT_SECRET", "dev-only-not-secret"), int(sys.argv[1]) if len(sys.argv) > 1 else 30))
