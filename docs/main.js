// Kinetics TreeGrid — Website JS

// Smooth-scroll for nav links
document.querySelectorAll('a[href^="#"]').forEach(a => {
  a.addEventListener('click', e => {
    const target = document.querySelector(a.getAttribute('href'));
    if (target) {
      e.preventDefault();
      target.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  });
});

// Fade-in sections on scroll
const observer = new IntersectionObserver((entries) => {
  entries.forEach(entry => {
    if (entry.isIntersecting) {
      entry.target.classList.add('visible');
      observer.unobserve(entry.target);
    }
  });
}, { threshold: 0.1 });

document.querySelectorAll('.feature-card, .pipeline-step, .install-card').forEach(el => {
  el.style.opacity = '0';
  el.style.transform = 'translateY(16px)';
  el.style.transition = 'opacity .4s ease, transform .4s ease';
  observer.observe(el);
});

document.addEventListener('DOMContentLoaded', () => {
  // Re-observe after styles applied
  setTimeout(() => {
    document.querySelectorAll('.feature-card, .pipeline-step, .install-card').forEach(el => {
      observer.observe(el);
    });
  }, 100);
});

// Mark elements visible
const style = document.createElement('style');
style.textContent = '.visible { opacity: 1 !important; transform: none !important; }';
document.head.appendChild(style);

// ── 3D Parallax Effect ──
const phoneMockup = document.querySelector('.phone-mockup');
const treeElement = document.querySelector('.parallax-tree');
let ticking = false;

window.addEventListener('scroll', () => {
  if (!phoneMockup) return;
  if (!ticking) {
    window.requestAnimationFrame(() => {
      updateParallax(window.scrollY);
      ticking = false;
    });
    ticking = true;
  }
});

function updateParallax(scrollY) {
  const max = window.innerHeight * 0.8;
  const progress = Math.min(scrollY / max, 1);
  
  // Phone tilts and straightens up as user scrolls down
  const rX = 10 + progress * 40;   // 10 -> 50 deg
  const rY = -15 + progress * 15;  // -15 -> 0 deg
  const rZ = 5 - progress * 5;     // 5 -> 0 deg
  
  phoneMockup.style.transform = `rotateX(${rX}deg) rotateY(${rY}deg) rotateZ(${rZ}deg)`;
  
  if (treeElement) {
    // Tree scales up and pops out of the screen Z-axis
    const tz = 40 + progress * 120;
    const s = 0.6 + progress * 0.4;
    treeElement.style.opacity = progress > 0.05 ? Math.min(progress * 2, 1) : 0;
    treeElement.style.transform = `translateX(-50%) translateZ(${tz}px) scale(${s})`;
  }
}

// Init on load
updateParallax(window.scrollY);
