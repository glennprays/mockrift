import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { Select } from "@/components/ui/combo";
import { DurationInput } from "@/components/ui/duration-input";

const OPTIONS = [
  { value: "GET", label: "GET" },
  { value: "POST", label: "POST" },
  { value: "PUT", label: "PUT", disabled: true },
  { value: "DELETE", label: "DELETE" },
];

describe("custom select", () => {
  it("is a labelled combobox that opens a listbox and selects with the keyboard", () => {
    const onChange = vi.fn();
    render(<Select value="GET" options={OPTIONS} onChange={onChange} label="Method" />);
    const box = screen.getByRole("combobox", { name: "Method" });
    expect(box).toHaveAttribute("aria-expanded", "false");
    fireEvent.keyDown(box, { key: "ArrowDown" });
    expect(box).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByRole("listbox", { name: "Method" })).toBeInTheDocument();
    fireEvent.keyDown(box, { key: "ArrowDown" });
    expect(box.getAttribute("aria-activedescendant")).toMatch(/opt-1$/);
    fireEvent.keyDown(box, { key: "Enter" });
    expect(onChange).toHaveBeenCalledWith("POST");
    expect(box).toHaveAttribute("aria-expanded", "false");
  });
  it("skips disabled options, supports Home/End, Escape and type-ahead", () => {
    const onChange = vi.fn();
    render(<Select value="POST" options={OPTIONS} onChange={onChange} label="Method" />);
    const box = screen.getByRole("combobox", { name: "Method" });
    fireEvent.keyDown(box, { key: "ArrowDown" });
    fireEvent.keyDown(box, { key: "ArrowDown" }); // POST -> (PUT disabled) -> DELETE
    expect(box.getAttribute("aria-activedescendant")).toMatch(/opt-3$/);
    fireEvent.keyDown(box, { key: "Home" });
    expect(box.getAttribute("aria-activedescendant")).toMatch(/opt-0$/);
    fireEvent.keyDown(box, { key: "Escape" });
    expect(box).toHaveAttribute("aria-expanded", "false");
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.keyDown(box, { key: "d" }); // type-ahead on a closed select selects
    expect(onChange).toHaveBeenCalledWith("DELETE");
  });
  it("does not open or change when disabled and never selects a disabled option by click", () => {
    const onChange = vi.fn();
    const { rerender } = render(<Select value="GET" options={OPTIONS} onChange={onChange} label="Method" disabled />);
    const box = screen.getByRole("combobox", { name: "Method" });
    expect(box).toBeDisabled();
    rerender(<Select value="GET" options={OPTIONS} onChange={onChange} label="Method" />);
    fireEvent.click(screen.getByRole("combobox", { name: "Method" }));
    fireEvent.click(screen.getByRole("option", { name: "PUT" }));
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("option", { name: "POST" }));
    expect(onChange).toHaveBeenCalledWith("POST");
  });
});

describe("duration input", () => {
  it("commits milliseconds from typed text, flags junk, keeps the last good value", () => {
    const onChange = vi.fn();
    render(<DurationInput valueMs={10_000} onChange={onChange} label="After" max={3_600_000} />);
    const input = screen.getByLabelText("After");
    expect(input).toHaveValue("10 s");
    expect(input).toHaveAttribute("type", "text");
    fireEvent.change(input, { target: { value: "2 min" } });
    expect(onChange).toHaveBeenLastCalledWith(120_000);
    fireEvent.change(input, { target: { value: "soon" } });
    expect(screen.getByRole("alert")).toHaveTextContent("Type a duration");
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(onChange).toHaveBeenCalledTimes(1);
    fireEvent.change(input, { target: { value: "2 h" } });
    expect(onChange).toHaveBeenCalledTimes(1);
    fireEvent.change(input, { target: { value: "90 min" } });
    expect(screen.getByRole("alert")).toHaveTextContent("At most 60 min");
    expect(onChange).toHaveBeenCalledTimes(1);
  });
});
