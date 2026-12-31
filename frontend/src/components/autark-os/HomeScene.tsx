export function HomeScene({ className }: { className: string }) {
  return (
    <svg className={className} aria-hidden="true" viewBox="0 0 940 242" preserveAspectRatio="xMaxYMid slice">
      <defs>
        <linearGradient id="sky" x2=".22" y2="1">
          <stop stopColor="#202265" />
          <stop offset=".45" stopColor="#605aca" />
          <stop offset=".78" stopColor="#df8bba" />
          <stop offset="1" stopColor="#ffbb91" />
        </linearGradient>
        <linearGradient id="lake" x2="0" y2="1">
          <stop stopColor="#ce90d0" />
          <stop offset="1" stopColor="#39397b" />
        </linearGradient>
        <radialGradient id="shine">
          <stop stopColor="#ffc984" stopOpacity=".94" />
          <stop offset="1" stopColor="#ff9777" stopOpacity="0" />
        </radialGradient>
        <linearGradient id="shade">
          <stop stopColor="#121b47" />
          <stop offset=".28" stopColor="#182057" stopOpacity=".94" />
          <stop offset=".66" stopColor="#243371" stopOpacity="0" />
        </linearGradient>
        <path id="tree" d="M0 0l-6 20 4-1-9 16 6-2-11 19 7-2-12 20 18-3v9h5V67l17 3-10-20 7 2-11-20 6 3-9-16 4 1z" />
      </defs>
      <path fill="url(#sky)" d="M0 0H940V242H0z" />
      {Array.from({ length: 90 }, (_, i) => (
        <circle
          key={i}
          cx={(i * 173.7) % 940}
          cy={(i * i * 17.7) % 120}
          r={i % 7 === 0 ? 1.25 : 0.7}
          fill="#fff"
          opacity={0.35 + (i % 4) * 0.16}
        />
      ))}
      <circle cx="628" cy="94" r="155" fill="url(#shine)" />
      <circle cx="628" cy="94" r="47" fill="#ffdfa9" />
      <path d="M454 83l126-5 35 5M534 112l137-5 28 5M685 51l70-3 39 3M397 48l53-19-27 13" fill="#fff1df" opacity=".66" />
      <path fill="#7a5fae" d="M270 157l228-87 49 47 36-15 48 28 94-63 42 18 47-32 126 70v75H270z" />
      <path fill="#dcc1f4" d="M451 88l47-18 49 47-47-33 6 13-17-14zm244 0 30-21 42 18-40-10-2 9-5-7z" />
      <path fill="#444084" d="M280 111l199-7 66 37 29-6 53 21 105-54 36 15 139-61 33 23v109H280z" />
      <path d="M380 161h560v81H380z" fill="url(#lake)" />
      {Array.from({ length: 32 }, (_, i) => (
        <rect
          key={i}
          fill="#ffe0b2"
          opacity={0.65 - i * 0.018}
          x={601 + Math.sin(i * 2) * 16 - i}
          y={163 + i * 2.6}
          width={16 + ((i * 37) % 56)}
          height="1.4"
        />
      ))}
      <path fill="#252952" d="M0 99l494 20 79 40-65 5 60 7-148 18H0zM940 120L808 94l-132 61 9 11 255 23z" />
      {[...Array(80)].map((_, i) => (
        <use
          key={i}
          href="#tree"
          fill="#252952"
          transform={
            'translate(' +
            (i < 40 ? 375 + i * 4.6 : 693 + (i - 40) * 6) +
            ',' +
            ((i < 40 ? 96 + i * 1.25 : 139 - (i - 40) * 1.35) - ((i * i) % 19)) +
            ') scale(' +
            (0.22 + (i % 4) * 0.062) +
            ')'
          }
        />
      ))}
      <path fill="#111d40" d="M940 156L770 153l-132 34 53 1-93 23 56 6-102 25h388z" />
      {[0.96, 1.55, 1.17, 2.1, 1.06, 1.78, 1.28].map((v, i) => (
        <use key={i} href="#tree" fill="#141e42" transform={'translate(' + (824 + i * 21) + ',' + (172 - v * 74) + ') scale(' + v + ')'} />
      ))}
      <g transform="translate(690 96)">
        <path d="M6 55l36-43 46 39v29H6z" fill="#893f5c" />
        <path d="M72 43h70v32l-70 5z" fill="#45294f" />
        <path d="M98 6h11v29H98z" fill="#2d2554" />
        <path d="M-4 54L41 0h70l43 49H80L41 10 3 57z" fill="#222354" />
        <path d="M40 0h71l43 49H80z" fill="#393675" />
        <path d="M-4 54L41 0h70" fill="none" stroke="#ffac89" strokeWidth="3" />
        {[0, 1, 2, 3, 4].map(i => (
          <path key={i} d={'M' + (51 + i * 12) + ' 3l39 43'} stroke="#565193" />
        ))}
        <circle fill="url(#shine)" cx="46" cy="59" r="54" opacity=".77" />
        <path fill="#ffdc87" d="M17 51h15v17H17zm23-24 8 10H32zm0 23h16v30H40zm50 5h14v12H90zm23-1h14v12h-14z" />
        <path d="M24 50v20m72-16v14m24-15v15" stroke="#904862" strokeWidth="2" />
        <path d="M40 80l-39 16 46-2-77 20 36-1 68-23-56 2 38-12" fill="#f5a583" opacity=".6" />
      </g>
      <path d="M0 132l427 32 115 38-53 3 113 37H0zM940 185l-66 17-130 40h196z" fill="#101733" />
      {[360, 407, 427, 477, 500, 888, 920].map((x, i) => (
        <use
          key={i}
          href="#tree"
          transform={'translate(' + x + ',' + (191 - ((i % 3) + 1) * 33) + ') scale(' + (0.57 + (i % 3) * 0.57) + ')'}
          fill="#101733"
        />
      ))}
      <path d="M0 0H940V242H0z" fill="url(#shade)" />
    </svg>
  );
}
