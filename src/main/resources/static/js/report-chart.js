/** Draws the one chart of a custom report from the JSON beside its canvas. Chart.js is served locally. */
(function () {
    'use strict';
    var canvas = document.querySelector('[data-report-chart]');
    var source = document.querySelector('[data-report-chart-data]');
    if (!canvas || !source || typeof Chart === 'undefined') return;
    var chart = JSON.parse(source.textContent);
    var line = chart.kind === 'line';
    var number = new Intl.NumberFormat('en-US', { maximumFractionDigits: 3 });
    Chart.defaults.font.family = 'Vazirmatn Persian, Vazirmatn, sans-serif';
    new Chart(canvas, {
        type: line ? 'line' : 'bar',
        data: {
            labels: chart.labels,
            datasets: [{
                label: chart.title, data: chart.values,
                borderColor: '#2563eb', backgroundColor: line ? 'rgba(37, 99, 235, .08)' : '#2563eb',
                borderWidth: line ? 2 : 0, borderRadius: line ? 0 : 4, maxBarThickness: 36,
                pointRadius: line && chart.values.length > 40 ? 0 : 3, fill: line, spanGaps: false
            }]
        },
        options: {
            responsive: true, maintainAspectRatio: false,
            interaction: { mode: 'index', intersect: false },
            plugins: {
                legend: { display: false },
                title: { display: true, text: chart.title, align: 'end', font: { weight: '600' } },
                tooltip: { rtl: true, callbacks: { label: function (item) { return item.raw == null ? '—' : number.format(item.raw); } } }
            },
            scales: { x: { grid: { display: false }, ticks: { maxRotation: 40 } }, y: { grid: { color: '#e2e8f0' }, beginAtZero: !line } }
        }
    });
})();
