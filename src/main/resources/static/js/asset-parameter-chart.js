// Axis labels are Latin digits. The Persian face covers no Latin, so the canvas
// must name the face we serve rather than a system font.
const CHART_FONT = 'Vazirmatn Persian, Vazirmatn, sans-serif';

/**
 * The arrays Chart.js plots. One extra category after the last reading continues that
 * reading's band, so a threshold that starts on the final point still has a visible segment.
 * The value series is null there and does not draw across the gap (`spanGaps` stays off).
 *
 * A null bound is a break: the sheet froze no band, or a state gate suppressed the parameter.
 */
function assetParameterChartModel(series) {
    const points = series && series.points ? series.points : [];
    const plotted = points.slice();
    if (points.length) {
        const last = points[points.length - 1];
        plotted.push({
            timestamp: last.timestamp,
            value: null,
            warningMin: last.warningMin,
            warningMax: last.warningMax,
            dangerMin: last.dangerMin,
            dangerMax: last.dangerMax
        });
    }
    const labels = plotted.map((p, i) => {
        if (i === plotted.length - 1 && points.length) return '';
        const d = new Date(p.timestamp);
        return d.toLocaleString('fa-IR', { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
    });
    return { labels, plotted };
}

function assetParameterBandDataset(plotted, key, color, label) {
    if (!plotted.some(p => p[key] != null)) return null;
    return {
        label: label,
        data: plotted.map(p => p[key] == null ? null : p[key]),
        borderColor: color,
        borderDash: [6, 4],
        borderWidth: 1.5,
        pointRadius: 0,
        spanGaps: false,
        stepped: 'after',
        fill: false
    };
}

/**
 * Where one plotted point came from, for its tooltip: a form filing or a round (2026-12-13).
 * The continuation category after the last reading has neither and says nothing.
 */
function assetParameterPointSource(point) {
    if (!point) return '';
    if (point.formSubmissionId != null) return 'منبع: فرم #' + point.formSubmissionId;
    if (point.logSheetId != null) return 'منبع: لاگ‌شیت #' + point.logSheetId;
    return '';
}

globalThis.assetParameterChartModel = assetParameterChartModel;
globalThis.assetParameterBandDataset = assetParameterBandDataset;
globalThis.assetParameterPointSource = assetParameterPointSource;

(function () {
    const island = document.getElementById('parameterChartSeries');
    if (!island || typeof Chart === 'undefined') return;
    let series;
    try {
        series = JSON.parse(island.textContent);
    } catch (e) {
        return;
    }
    const model = assetParameterChartModel(series);
    if (!model.plotted.length) return;

    const datasets = [{
        // A middot, not parentheses: this label is drawn into an RTL canvas where the
        // paired glyphs mirror.
        label: series.fieldLabel + (series.unit ? ' · ' + series.unit : ''),
        data: model.plotted.map(p => p.value),
        borderColor: '#2563eb',
        backgroundColor: 'rgba(37, 99, 235, 0.08)',
        borderWidth: 2.5,
        pointRadius: model.plotted.map(p => p.value == null ? 0 : (p.formSubmissionId != null ? 6 : 4)),
        pointHoverRadius: 7,
        // A filing's reading is a diamond in another colour, so the two sources are told apart
        // without a tooltip; the tooltip names the round or filing.
        pointStyle: model.plotted.map(p => p.formSubmissionId != null ? 'rectRot' : 'circle'),
        pointBackgroundColor: model.plotted.map(p => p.formSubmissionId != null ? '#0891b2' : '#2563eb'),
        tension: 0.25,
        spanGaps: false,
        fill: true
    }];

    const warningMin = assetParameterBandDataset(model.plotted, 'warningMin', '#f59e0b', 'هشدار · حداقل');
    const warningMax = assetParameterBandDataset(model.plotted, 'warningMax', '#f59e0b', 'هشدار · حداکثر');
    const dangerMin = assetParameterBandDataset(model.plotted, 'dangerMin', '#ef4444', 'خطر · حداقل');
    const dangerMax = assetParameterBandDataset(model.plotted, 'dangerMax', '#ef4444', 'خطر · حداکثر');
    [warningMin, warningMax, dangerMin, dangerMax].forEach(ds => { if (ds) datasets.push(ds); });

    new Chart(document.getElementById('parameterChart'), {
        type: 'line',
        data: { labels: model.labels, datasets },
        options: {
            responsive: true,
            maintainAspectRatio: false,
            interaction: { mode: 'index', intersect: false },
            plugins: {
                legend: {
                    position: 'bottom',
                    labels: { usePointStyle: true, padding: 16, font: { family: CHART_FONT } }
                },
                tooltip: {
                    rtl: true,
                    titleFont: { family: CHART_FONT },
                    bodyFont: { family: CHART_FONT },
                    filter: item => item.raw != null,
                    callbacks: {
                        footer: items => items.length
                            ? assetParameterPointSource(model.plotted[items[0].dataIndex])
                            : ''
                    }
                }
            },
            scales: {
                x: {
                    grid: { display: false },
                    ticks: { font: { family: CHART_FONT, size: 11 }, maxRotation: 45 }
                },
                y: {
                    grid: { color: 'rgba(148, 163, 184, 0.2)' },
                    ticks: { font: { family: CHART_FONT } }
                }
            }
        }
    });
})();
