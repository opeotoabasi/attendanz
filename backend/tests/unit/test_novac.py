"""Reading Novac's answers, in the shapes its test mode returned on 2026-12-14."""

from typing import Any

import pytest

from attendanz.novac import HttpNovac, NovacError


def _novac(monkeypatch: pytest.MonkeyPatch, data: Any) -> tuple[HttpNovac, list[tuple[Any, ...]]]:
    novac = HttpNovac("https://api.example.test", "nc_testpk_x", "nc_testsk_x")
    calls: list[tuple[Any, ...]] = []

    def answer(method: str, path: str, key: str, body: Any = None) -> Any:
        calls.append((method, path, key, body))
        return data

    monkeypatch.setattr(novac, "_call", answer)
    return novac, calls


def test_transfer_account(monkeypatch: pytest.MonkeyPatch) -> None:
    novac, calls = _novac(
        monkeypatch,
        {
            "transactionReference": "ATZ1",
            "amount": 300.000000,
            "fee": 4.50,
            "accountName": "Test Student",
            "accountNumber": "3547762513",
            "bankName": "United Bank for Africa ",
            "expiresInMinute": 20,
            "totalAmountPayable": 300.000000,
        },
    )
    account = novac.bank_transfer("ATZ1")
    assert (account.bank_name, account.account_number) == ("United Bank for Africa", "3547762513")
    assert (account.amount, account.expires_in_minutes) == (300, 20)
    assert calls[0][2] == "nc_testpk_x"  # the public key is enough


def test_ussd_banks_and_code(monkeypatch: pytest.MonkeyPatch) -> None:
    banks = {
        "bankDetails": [{"bank_name": "Test Bank 1", "bank_code": "000", "ussd_string": "*1#"}]
    }
    novac, _ = _novac(monkeypatch, banks)
    assert [(b.code, b.name) for b in novac.ussd_banks()] == [("000", "Test Bank 1")]
    novac, calls = _novac(monkeypatch, {"isSuccessful": True, "ussdString": "*123*1#"})
    assert novac.ussd("ATZ1", "000") == "*123*1#"
    assert calls[0][3] == {"transactionReference": "ATZ1", "bankCode": "000"}


@pytest.mark.parametrize("code", ["tel:999", "*123# & rm", "", None, "0803"])
def test_a_strange_ussd_code_is_not_passed_on(
    monkeypatch: pytest.MonkeyPatch, code: str | None
) -> None:
    novac, _ = _novac(monkeypatch, {"ussdString": code})
    with pytest.raises(NovacError):
        novac.ussd("ATZ1", "000")


def test_test_keys_mean_test_payments() -> None:
    assert HttpNovac("https://x.test", "nc_testpk_a", "nc_testsk_a").domain == "test"
    assert HttpNovac("https://x.test", "nc_livepk_a", "nc_livesk_a").domain == "live"
