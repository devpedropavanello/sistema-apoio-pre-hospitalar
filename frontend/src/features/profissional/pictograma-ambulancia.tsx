type Props = {
  readonly className?: string;
};

export function PictogramaAmbulancia({ className }: Props) {
  return (
    <svg
      className={className}
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="currentColor"
      aria-hidden="true"
      focusable="false"
    >
      <path
        fillRule="evenodd"
        d="M3.5 7h11v2.5h4.1l3.4 3.7V16a1 1 0 0 1-1 1h-1.4a2.6 2.6 0 0 0-5.2 0h-4.3a2.6 2.6 0 0 0-5.2 0H3a1 1 0 0 1-1-1V8.5A1.5 1.5 0 0 1 3.5 7zM7.45 9h1.6v1.6h1.6v1.6h-1.6v1.6h-1.6v-1.6h-1.6v-1.6h1.6zM15.6 10.7h2.5l2.1 2.3h-4.6z"
      />
      <circle cx="7.5" cy="17.4" r="1.9" />
      <circle cx="17" cy="17.4" r="1.9" />
      <path d="M7 4.9h2.5V7H7z" />
      <path
        d="M8.25 1.6v1.5M5.3 2.7l.9.9M11.2 2.7l-.9.9"
        fill="none"
        stroke="currentColor"
        strokeWidth={1.4}
        strokeLinecap="round"
      />
    </svg>
  );
}
