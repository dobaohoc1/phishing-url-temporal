"""Các kiến trúc học sâu cho URL: CharCNN, BiLSTM, CNN-BiLSTM, Transformer, Hybrid."""
from __future__ import annotations

import math
import os

os.environ.setdefault("KMP_DUPLICATE_LIB_OK", "TRUE")
os.environ.setdefault("OMP_NUM_THREADS", "1")

import torch
from torch import nn
from torch.nn import functional as F


class CharCNN(nn.Module):
    def __init__(self, vocab_size: int, emb_dim: int = 64, filters: int = 64, lex_dim: int = 0, dropout: float = 0.3):
        super().__init__()
        self.emb = nn.Embedding(vocab_size, emb_dim, padding_idx=0)
        self.convs = nn.ModuleList([
            nn.Conv1d(emb_dim, filters, k, padding=k // 2) for k in (3, 4, 5)
        ])
        self.drop = nn.Dropout(dropout)
        self.lex = None
        if lex_dim:
            self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout))
        self.head = nn.Linear(filters * 3 + (64 if lex_dim else 0), 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        e = self.emb(x_char).transpose(1, 2)  # B, E, L
        feats = []
        for conv in self.convs:
            h = torch.relu(conv(e))
            feats.append(h.max(dim=2).values)
        h = torch.cat(feats, dim=1)
        if self.lex is not None and x_lex is not None:
            h = torch.cat([h, self.lex(x_lex)], dim=1)
        return self.head(self.drop(h)).squeeze(1)


class BiLSTM(nn.Module):
    def __init__(self, vocab_size: int, emb_dim: int = 64, hidden: int = 96, lex_dim: int = 0, dropout: float = 0.3):
        super().__init__()
        self.emb = nn.Embedding(vocab_size, emb_dim, padding_idx=0)
        self.lstm = nn.LSTM(emb_dim, hidden, batch_first=True, bidirectional=True)
        self.att = nn.Linear(hidden * 2, 1)
        self.drop = nn.Dropout(dropout)
        self.lex = None
        if lex_dim:
            self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout))
        self.head = nn.Linear(hidden * 2 + (64 if lex_dim else 0), 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        mask = x_char != 0
        e = self.emb(x_char)
        h, _ = self.lstm(e)
        score = self.att(h).squeeze(-1).masked_fill(~mask, -1e9)
        w = torch.softmax(score, dim=1).unsqueeze(-1)
        z = (h * w).sum(dim=1)
        if self.lex is not None and x_lex is not None:
            z = torch.cat([z, self.lex(x_lex)], dim=1)
        return self.head(self.drop(z)).squeeze(1)


class CNNBiLSTM(nn.Module):
    def __init__(self, vocab_size: int, emb_dim: int = 64, filters: int = 64, hidden: int = 96,
                 lex_dim: int = 0, dropout: float = 0.3):
        super().__init__()
        self.emb = nn.Embedding(vocab_size, emb_dim, padding_idx=0)
        self.conv = nn.Conv1d(emb_dim, filters, 5, padding=2)
        self.lstm = nn.LSTM(filters, hidden, batch_first=True, bidirectional=True)
        self.att = nn.Linear(hidden * 2, 1)
        self.drop = nn.Dropout(dropout)
        self.lex = None
        if lex_dim:
            self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout))
        self.head = nn.Linear(hidden * 2 + (64 if lex_dim else 0), 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        mask = x_char != 0
        e = self.emb(x_char).transpose(1, 2)
        e = torch.relu(self.conv(e)).transpose(1, 2)
        h, _ = self.lstm(e)
        score = self.att(h).squeeze(-1).masked_fill(~mask, -1e9)
        w = torch.softmax(score, dim=1).unsqueeze(-1)
        z = (h * w).sum(dim=1)
        if self.lex is not None and x_lex is not None:
            z = torch.cat([z, self.lex(x_lex)], dim=1)
        return self.head(self.drop(z)).squeeze(1)


class PositionalEncoding(nn.Module):
    def __init__(self, d_model: int, max_len: int = 512):
        super().__init__()
        pe = torch.zeros(max_len, d_model)
        pos = torch.arange(0, max_len, dtype=torch.float32).unsqueeze(1)
        div = torch.exp(torch.arange(0, d_model, 2, dtype=torch.float32) * (-math.log(10000.0) / d_model))
        pe[:, 0::2] = torch.sin(pos * div)
        pe[:, 1::2] = torch.cos(pos * div)
        self.register_buffer("pe", pe.unsqueeze(0))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return x + self.pe[:, : x.size(1)]


class CharTransformer(nn.Module):
    def __init__(self, vocab_size: int, emb_dim: int = 64, nhead: int = 4,
                 num_layers: int = 2, ff_dim: int = 128, lex_dim: int = 0, dropout: float = 0.2):
        super().__init__()
        self.emb = nn.Embedding(vocab_size, emb_dim, padding_idx=0)
        self.pos = PositionalEncoding(emb_dim)
        layer = nn.TransformerEncoderLayer(
            d_model=emb_dim, nhead=nhead, dim_feedforward=ff_dim,
            dropout=dropout, batch_first=True, norm_first=True,
        )
        self.encoder = nn.TransformerEncoder(layer, num_layers=num_layers)
        self.drop = nn.Dropout(dropout)
        self.lex = None
        if lex_dim:
            self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout))
        self.head = nn.Linear(emb_dim + (64 if lex_dim else 0), 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        mask = x_char != 0
        h = self.encoder(self.pos(self.emb(x_char)), src_key_padding_mask=~mask)
        denom = mask.sum(dim=1, keepdim=True).clamp(min=1)
        z = (h * mask.unsqueeze(-1)).sum(dim=1) / denom
        if self.lex is not None and x_lex is not None:
            z = torch.cat([z, self.lex(x_lex)], dim=1)
        return self.head(self.drop(z)).squeeze(1)


class RotaryBlock(nn.Module):
    """Attention hai chiều với RoPE và nhánh SwiGLU."""

    def __init__(self, width: int, heads: int, dropout: float) -> None:
        super().__init__()
        self.heads = heads
        self.head_dim = width // heads
        self.dropout = dropout
        self.attention_norm = nn.RMSNorm(width)
        self.qkv = nn.Linear(width, 3 * width, bias=False)
        self.attention_output = nn.Linear(width, width, bias=False)
        self.feedforward_norm = nn.RMSNorm(width)
        self.gate_value = nn.Linear(width, 4 * width, bias=False)
        self.feedforward_output = nn.Linear(2 * width, width, bias=False)
        self.residual_dropout = nn.Dropout(dropout)

    @staticmethod
    def rotate(x: torch.Tensor, cos: torch.Tensor, sin: torch.Tensor) -> torch.Tensor:
        even, odd = x[..., ::2], x[..., 1::2]
        return torch.stack((even * cos - odd * sin, odd * cos + even * sin), dim=-1).flatten(-2)

    def forward(self, x: torch.Tensor, key_mask: torch.Tensor,
                cos: torch.Tensor, sin: torch.Tensor) -> torch.Tensor:
        batch, length, width = x.shape
        qkv = self.qkv(self.attention_norm(x)).reshape(batch, length, 3, self.heads, self.head_dim)
        query, key, value = qkv.permute(2, 0, 3, 1, 4).unbind(0)
        context = F.scaled_dot_product_attention(
            self.rotate(query, cos, sin), self.rotate(key, cos, sin), value,
            attn_mask=key_mask, dropout_p=self.dropout if self.training else 0.0,
        )
        context = context.transpose(1, 2).reshape(batch, length, width)
        x = x + self.residual_dropout(self.attention_output(context))
        gate, value = self.gate_value(self.feedforward_norm(x)).chunk(2, dim=-1)
        return x + self.residual_dropout(self.feedforward_output(F.silu(gate) * value))


class PatchTransformer(nn.Module):
    """Gộp cụm 4 ký tự rồi áp attention để giảm chi phí CPU."""

    def __init__(self, vocab_size: int, lex_dim: int, dropout: float = 0.1) -> None:
        super().__init__()
        width, heads = 64, 4
        self.patch_size = 4
        self.embedding = nn.Embedding(vocab_size, width, padding_idx=0)
        self.patch_embedding = nn.Conv1d(width, width, self.patch_size, stride=self.patch_size, bias=False)
        self.blocks = nn.ModuleList(RotaryBlock(width, heads, dropout) for _ in range(3))
        self.norm = nn.RMSNorm(width)
        frequency = 10000.0 ** (-torch.arange(0, width // heads, 2, dtype=torch.float32) / (width // heads))
        self.register_buffer("frequency", frequency, persistent=False)
        self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout)) if lex_dim else None
        self.head = nn.Linear(width + (64 if lex_dim else 0), 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        x_char = F.pad(x_char, (0, -x_char.size(1) % self.patch_size))
        valid = (x_char != 0).reshape(x_char.size(0), -1, self.patch_size).any(dim=-1)
        keys = valid.clone()
        keys[:, 0] |= ~valid.any(dim=1)
        hidden = self.patch_embedding(self.embedding(x_char).transpose(1, 2)).transpose(1, 2)
        angle = torch.arange(hidden.size(1), device=hidden.device)[:, None] * self.frequency
        cos, sin = angle.cos(), angle.sin()
        for block in self.blocks:
            hidden = block(hidden, keys[:, None, None, :], cos, sin)
        pooled = (self.norm(hidden) * valid.unsqueeze(-1)).sum(dim=1)
        pooled = pooled / valid.sum(dim=1, keepdim=True).clamp(min=1)
        if self.lex is not None:
            if x_lex is None:
                raise ValueError("PatchTransformer cần x_lex khi bật nhánh lexical")
            pooled = torch.cat((pooled, self.lex(x_lex)), dim=1)
        return self.head(pooled).squeeze(1)


class Hybrid(nn.Module):
    """CNN đa kernel, BiLSTM và nhánh lexical."""

    def __init__(self, vocab_size: int, emb_dim: int = 64, filters: int = 64,
                 hidden: int = 96, lex_dim: int = 0, dropout: float = 0.35,
                 kernels: tuple[int, ...] = (3, 5, 7), attention: bool = True):
        super().__init__()
        self.emb = nn.Embedding(vocab_size, emb_dim, padding_idx=0)
        self.convs = nn.ModuleList([
            nn.Conv1d(emb_dim, filters, k, padding=k // 2) for k in kernels
        ])
        self.lstm = nn.LSTM(filters * len(kernels), hidden, batch_first=True, bidirectional=True)
        self.att = nn.Linear(hidden * 2, 1) if attention else None
        self.drop = nn.Dropout(dropout)
        self.lex = None
        if lex_dim:
            self.lex = nn.Sequential(nn.Linear(lex_dim, 64), nn.ReLU(), nn.Dropout(dropout))
        self.head = nn.Sequential(
            nn.Linear(hidden * 2 + (64 if lex_dim else 0), 128),
            nn.ReLU(),
            nn.Dropout(dropout),
            nn.Linear(128, 1),
        )

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        return self.forward_embedded(self.emb(x_char), x_char != 0, x_lex)[0]

    def forward_embedded(self, embedding, mask, x_lex=None):
        e = embedding.transpose(1, 2)
        feats = [torch.relu(c(e)) for c in self.convs]
        # đưa về cùng độ dài thời gian (đã padding same)
        e = torch.cat(feats, dim=1).transpose(1, 2)
        h, _ = self.lstm(e)
        if self.att is None:
            weights = mask / mask.sum(dim=1, keepdim=True).clamp(min=1)
        else:
            score = self.att(h).squeeze(-1).masked_fill(~mask, -1e9)
            weights = torch.softmax(score, dim=1)
        z = (h * weights.unsqueeze(-1)).sum(dim=1)
        if self.lex is not None and x_lex is not None:
            z = torch.cat([z, self.lex(x_lex)], dim=1)
        return self.head(self.drop(z)).squeeze(1), weights


class LexicalLR(nn.Module):
    """Baseline tuyến tính chỉ dùng 20 đặc trưng lexical."""

    def __init__(self, lex_dim: int, dropout: float = 0.0):
        super().__init__()
        self.drop = nn.Dropout(dropout)
        self.head = nn.Linear(lex_dim, 1)

    def forward(self, x_char: torch.Tensor, x_lex: torch.Tensor | None = None) -> torch.Tensor:
        if x_lex is None:
            raise ValueError("LexicalLR cần x_lex")
        return self.head(self.drop(x_lex)).squeeze(1)


def build_model(name: str, vocab_size: int, lex_dim: int, variant: str = "full") -> nn.Module:
    name = name.lower()
    if variant != "full" and name != "hybrid":
        raise ValueError("Ablation chỉ áp dụng cho Hybrid")
    if name in {"lexical", "lexical_lr"}:
        return LexicalLR(lex_dim)
    if name == "charcnn":
        return CharCNN(vocab_size, lex_dim=lex_dim)
    if name == "bilstm":
        return BiLSTM(vocab_size, lex_dim=lex_dim)
    if name == "cnn_bilstm":
        return CNNBiLSTM(vocab_size, lex_dim=lex_dim)
    if name == "transformer":
        return CharTransformer(vocab_size, lex_dim=lex_dim)
    if name == "patch_transformer":
        return PatchTransformer(vocab_size, lex_dim)
    if name == "hybrid":
        return Hybrid(
            vocab_size, lex_dim=lex_dim, attention=variant != "no_attention",
            kernels=(5, 5, 5) if variant == "kernel5" else (3, 5, 7),
        )
    raise ValueError(f"unknown model: {name}")
