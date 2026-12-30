export function Cinema() {
  return (
    <svg viewBox="0 0 620 244" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
      <defs>
        <linearGradient id="evening" x2=".4" y2="1">
          <stop stopColor="#151550" />
          <stop offset=".4" stopColor="#7850d7" />
          <stop offset=".71" stopColor="#f986a9" />
          <stop offset="1" stopColor="#372568" />
        </linearGradient>
        <linearGradient id="moon" x1="0" y1="0" x2=".3" y2="1">
          <stop stopColor="#fff9cf" />
          <stop offset="1" stopColor="#f6a2c0" />
        </linearGradient>
        <linearGradient id="frost" x2=".4" y2="1">
          <stop stopColor="#d1caff" />
          <stop offset="1" stopColor="#7463d4" />
        </linearGradient>
        <linearGradient id="lake" x2="0" y2="1">
          <stop stopColor="#ba99fe" />
          <stop offset="1" stopColor="#534ab2" />
        </linearGradient>
        <radialGradient id="glow">
          <stop stopColor="#ffb769" stopOpacity=".75" />
          <stop offset="1" stopColor="#fc96ca" stopOpacity="0" />
        </radialGradient>
        <path id="fir" d="M0 0l-5 16 3-1-6 12 4-1-7 14 5-1-8 14h28L6 39l5 1-7-14 4 1-6-12 3 1z" />
      </defs>
      <path fill="url(#evening)" d="M0 0h620v244H0z" />
      <circle cx="452" cy="94" r="152" fill="url(#glow)" />
      {Array.from({ length: 86 }, (_, i) => (
        <circle
          key={i}
          cx={(i * 78.39) % 619}
          cy={(i * i * 47.4) % 116}
          r={i % 9 === 1 ? 1.35 : 0.7}
          fill="#fff"
          opacity={0.35 + (i % 6) * 0.115}
        />
      ))}
      <circle cx="452" cy="94" r="56" fill="url(#moon)" />
      <path d="M350 60l72-40-24 16zM513 41l35-20-27 17z" fill="#fee8fb" />
      <path d="M335 99l89-3 15 4h-70zm145-21 38-5 29 4-8 2h-60zm-86 38 63-4 51 5h-115z" fill="#ffe1ff" opacity=".5" />
      <path fill="#8057bb" d="M145 159l91-76 32 24 45-14 50 36 18-9 46 23 16-10 26-6 24-24 32 12 28-36 67-28v140H145z" />
      <path fill="#493893" d="M132 175L289 87l16 10 26-19 22 20 7-2 29 27 47 37 30 2 28-20 26-12 37-42 26 24 37-13v94H132z" />
      <path
        fill="url(#frost)"
        d="M331 78l22 20 7-2 29 27 22 18-42-17-9-14-5 4-18-20 2 14-16-14-31 16zm226 10-12 23 4-4-9 18 30-22 14 12z"
      />
      <path fill="#362b80" d="M213 174l47-68 37 14 21-9 51 26 36 23 31 4 69-16 29-5 28-15 58-37v99H213z" />
      <path fill="url(#lake)" d="M0 164h620v80H0z" />
      {Array.from({ length: 36 }, (_, i) => (
        <rect
          key={i}
          rx="1"
          x={451 - ((i * 41) % 39) - i / 2}
          y={165 + i * 2.3}
          width={15 + ((i * 49) % 51)}
          height={1 + (i % 2)}
          fill="#ffd1cb"
          opacity={0.88 - i / 50}
        />
      ))}
      <path fill="#242259" d="M0 100l328 42 35 15 58 10-331 9zm620 13-80 36-48 20 128 3z" />
      <g fill="#232152">
        {Array.from({ length: 36 }, (_, i) => (
          <use
            key={i}
            href="#fir"
            transform={
              'translate(' +
              (524 + i * 3.35) +
              ' ' +
              (154 - i - ((i * 57) % 29)) +
              ') scale(' +
              (0.25 + ((i * 57) % 29) / 44) +
              ')'
            }
          />
        ))}
      </g>
      <g fill="#111435">
        <path d="M0 164l265-1 89 21 22 21 51 13-77 3 32 7 110 16H0zm620 5-55 24-32 6-29 11 47 5-20 10-63 19h152z" />
        {Array.from({ length: 28 }, (_, i) => (
          <use
            key={i}
            href="#fir"
            transform={
              'translate(' +
              (265 + i * 4) +
              ' ' +
              (171 + i * 0.9 - ((i * 73) % 48)) +
              ') scale(' +
              (0.26 + ((i * 73) % 48) / 43) +
              ')'
            }
          />
        ))}
        {Array.from({ length: 14 }, (_, i) => (
          <use
            key={i}
            href="#fir"
            transform={
              'translate(' +
              (540 + i * 7) +
              ' ' +
              (169 - i * 4 - ((i * 97) % 83)) +
              ') scale(' +
              (0.7 + ((i * 97) % 83) / 46) +
              ')'
            }
          />
        ))}
      </g>
    </svg>
  );
}
export function Vinyl() {
  return (
    <svg viewBox="0 0 480 244" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
      <defs>
        <linearGradient id="music">
          <stop stopColor="#042736" />
          <stop offset="1" stopColor="#3bd8c3" />
        </linearGradient>
        <linearGradient id="shine" x2=".28" y2=".92">
          <stop stopColor="#0c2136" />
          <stop offset=".22" stopColor="#38586c" />
          <stop offset=".48" stopColor="#071a2d" />
          <stop offset=".74" stopColor="#30536a" />
          <stop offset="1" stopColor="#071827" />
        </linearGradient>
      </defs>
      <path fill="url(#music)" d="M0 0h480v244H0z" />
      <circle cx="353" cy="121" r="148" stroke="#7effe8" strokeWidth="38" fill="none" opacity=".24" />
      <g transform="translate(375 127) rotate(-26)">
        <circle cy="8" r="109" fill="#00192a" opacity=".4" />
        <circle r="108" fill="url(#shine)" stroke="#01152a" strokeWidth="2" />
        {Array.from({ length: 25 }, (_, i) => (
          <circle key={i} r={44 + i * 2.48} fill="none" stroke="#96efed" strokeWidth={i % 6 ? 0.45 : 1} opacity=".3" />
        ))}
        <circle r="41" fill="#f8af72" />
        <path d="M-40 4h80a40 40 0 0 1-80 0" fill="#fa795d" />
        <path stroke="#fff1c6" strokeWidth="2.5" d="M-18 -15h36M-12 -10h24" />
        <circle r="5" fill="#082039" />
      </g>
      <path d="M473 10l-31 84-15 15" fill="none" stroke="#f6d9a7" strokeWidth="6" />
      <rect x="412" y="100" width="18" height="32" rx="3" transform="rotate(42 421 116)" fill="#ffedc8" />
    </svg>
  );
}
