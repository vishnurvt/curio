import { Search as Glass, X } from "lucide-react";
import { useRef } from "react";

interface Props {
  text: string;
  placeholder: string;
  /** Start here right away. Only where that doesn't open a keyboard over the page. */
  eager?: boolean;
  onChange: (text: string) => void;
}

export function Search({ text, placeholder, eager = false, onChange }: Props) {
  const input = useRef<HTMLInputElement>(null);
  return (
    <form className="search" role="search" onSubmit={(event) => event.preventDefault()}>
      <Glass size={18} strokeWidth={1.75} aria-hidden="true" />
      <input
        ref={input}
        type="search"
        value={text}
        placeholder={placeholder}
        aria-label="Search all listings"
        autoComplete="off"
        spellCheck={false}
        maxLength={100}
        autoFocus={eager}
        onChange={(event) => onChange(event.target.value)}
      />
      {text && (
        <button
          type="button"
          className="icon-button"
          aria-label="Clear search"
          onClick={() => {
            onChange("");
            input.current?.focus();
          }}
        >
          <X size={18} strokeWidth={1.75} aria-hidden="true" />
        </button>
      )}
    </form>
  );
}
