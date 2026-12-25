"""Cùng một quy tắc cho URL huấn luyện, đánh giá và công cụ desktop."""
from urllib.parse import urlsplit

def root_path(url: str) -> str:
    # Chỉ thêm / nếu phần đường dẫn rỗng. Giữ nguyên query, fragment, hoa thường và %.
    s=url.strip()
    try:
        parts=urlsplit(s)
        if parts.scheme not in ("http","https") or not parts.hostname or parts.path:
            return s
        cut=min(s.find(mark) if mark in s else len(s) for mark in "?#")
        return s[:cut]+"/"+s[cut:]
    except ValueError:
        return s

def self_test():
    examples={
        "https://example.org":"https://example.org/",
        "http://EXAMPLE.ORG:80?Q=A":"http://EXAMPLE.ORG:80/?Q=A",
        "https://example.org#x":"https://example.org/#x",
        "https://example.org/#x":"https://example.org/#x",
        "https://example.org/Path%2F":"https://example.org/Path%2F",
        "https://example.org//":"https://example.org//",
        "https://[::1]:443":"https://[::1]:443/",
        "https://example.org/a/":"https://example.org/a/",
        "https://example.org?":"https://example.org/?",
        "bad":"bad"}
    for a,b in examples.items():
        if root_path(a)!=b or root_path(b)!=b:
            raise AssertionError((a,b))
    return len(examples)

