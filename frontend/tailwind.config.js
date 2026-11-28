/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        ink: { DEFAULT: '#17162A', soft: '#4A4860', faint: '#8A889C' },
        paper: { DEFAULT: '#F4F5F7', raised: '#FFFFFF', sunk: '#E9EAEE' },
        line: '#DCDDE3',
        teal: { DEFAULT: '#0F6E68', dark: '#0A524D', tint: '#E3F1EF' },
        safelight: { DEFAULT: '#F2A20C', tint: '#FDF1D8', ink: '#7A4E00' },
        danger: { DEFAULT: '#B4232C', tint: '#FBE7E8' },
      },
      fontFamily: {
        display: ['"Bricolage Grotesque"', 'system-ui', 'sans-serif'],
        sans: ['"Instrument Sans"', 'system-ui', 'sans-serif'],
      },
    },
  },
  plugins: [],
};
