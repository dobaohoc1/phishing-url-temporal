"""Chỉ dùng trong đối chứng hostname, không mở địa chỉ URL."""
from .data import host_of

def host_input(url):
    h=host_of(url)
    if ":" in h:
        h="["+h+"]"
    return "https://"+h+"/"

