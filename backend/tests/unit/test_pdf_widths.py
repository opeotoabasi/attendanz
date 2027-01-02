"""The matric column grows to fit long matric numbers, so they never run into the name."""

from reportlab.lib.units import mm

from attendanz import pdf


def setup_module() -> None:
    pdf._register_fonts()


def test_short_matric_numbers_keep_the_usual_width() -> None:
    assert pdf.matric_width(["EEG/2025/045", "CSC/2021/100"], 8.5, 31 * mm, 50 * mm) == 31 * mm


def test_a_long_matric_number_widens_the_column_enough() -> None:
    long = "DEMO/550181419/111"
    width = pdf.matric_width(["EEG/2025/045", long], 8.5, 31 * mm, 50 * mm)
    assert width > 31 * mm
    assert pdf.text_width(long, 8.5) <= width - 6 * mm


def test_a_very_long_matric_number_stops_at_the_limit_and_shrinks_to_fit() -> None:
    huge = "FACULTYOFENGINEERING/2025/000012345"
    width = pdf.matric_width([huge], 8.5, 31 * mm, 50 * mm)
    assert width == 50 * mm
    size = pdf.matric_size(huge, width, 8.5)
    assert size < 8.5
    assert pdf.text_width(huge, size) <= width - 6 * mm + 0.01


def test_no_matric_numbers_at_all() -> None:
    assert pdf.matric_width(["", ""], 9, 38 * mm, 62 * mm) == 38 * mm
    assert pdf.matric_size("", 38 * mm, 9) == 9
