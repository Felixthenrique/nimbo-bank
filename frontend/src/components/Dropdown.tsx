import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { Icon } from "./Icon";

type Option = { value: string; label: string };

export function Dropdown({
  label,
  value,
  options,
  onChange,
  disabled = false,
}: {
  label: string;
  value: string;
  options: Option[];
  onChange: (value: string) => void;
  disabled?: boolean;
}) {
  const id = useId();
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const selected = Math.max(
    0,
    options.findIndex((option) => option.value === value),
  );
  const [active, setActive] = useState(selected);
  function close(focus = false) {
    setOpen(false);
    if (focus) trigger.current?.focus();
  }
  function select(next: string) {
    onChange(next);
    close(true);
  }
  function show() {
    if (disabled || !options.length) return;
    setActive(selected);
    setOpen(true);
  }
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const option = list.current?.children[active] as HTMLElement | undefined;
    option?.focus({ preventScroll: true });
    if (option && list.current) {
      const top = option.offsetTop;
      if (top < list.current.scrollTop) list.current.scrollTop = top;
      if (
        top + option.offsetHeight >
        list.current.scrollTop + list.current.clientHeight
      )
        list.current.scrollTop =
          top + option.offsetHeight - list.current.clientHeight;
    }
  }, [open, active]);
  function onKey(event: KeyboardEvent<HTMLElement>) {
    if (event.key === "Escape" && open) {
      event.preventDefault();
      close(true);
      return;
    }
    if (event.key === "Tab" && open) {
      close(true);
      return;
    }
    if (
      event.key === "ArrowDown" ||
      event.key === "ArrowUp" ||
      event.key === "Home" ||
      event.key === "End"
    ) {
      event.preventDefault();
      if (!open) {
        show();
        return;
      }
      setActive((i) =>
        event.key === "Home"
          ? 0
          : event.key === "End"
            ? options.length - 1
            : Math.max(
                0,
                Math.min(
                  options.length - 1,
                  i + (event.key === "ArrowDown" ? 1 : -1),
                ),
              ),
      );
    }
  }
  return (
    <div className="field nimbo-dropdown" ref={root} onKeyDown={onKey}>
      <span id={id + "-label"} className="field__label">
        {label}
      </span>
      <button
        ref={trigger}
        type="button"
        className="nimbo-dropdown__trigger input"
        aria-labelledby={id + "-label " + id + "-value"}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? id + "-list" : undefined}
        disabled={disabled}
        onClick={() => (open ? close() : show())}
      >
        <span id={id + "-value"}>
          {options[selected]?.label ?? "Selecionar"}
        </span>
        <Icon name="down" size={18} />
      </button>
      {open && !disabled && (
        <div
          ref={list}
          id={id + "-list"}
          className="nimbo-dropdown__options"
          role="listbox"
          aria-labelledby={id + "-label"}
        >
          {options.map((option, index) => (
            <button
              type="button"
              role="option"
              key={option.value}
              tabIndex={active === index ? 0 : -1}
              aria-selected={option.value === value}
              onClick={() => select(option.value)}
              className={option.value === value ? "is-selected" : ""}
            >
              {option.label}
              {option.value === value && <Icon name="check" size={17} />}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
